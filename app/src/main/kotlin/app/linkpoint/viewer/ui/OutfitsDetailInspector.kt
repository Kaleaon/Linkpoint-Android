package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.launch

@Composable
internal fun OutfitsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    var isLocalOutfitActionBusy by remember { mutableStateOf(false) }
    val isConnected = connState == ConnectionState.CONNECTED
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy || isLocalOutfitActionBusy,
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(inv) {
        if (inv.rootId != null || inv.folders.isNotEmpty()) {
            selectionState.pruneStaleInventory(inv)
        }
    }

    val folderId = selectionState.selectedOutfitFolderId
    val folder = remember(inv, folderId) { folderId?.let { inv.folders[it] } }
    val folderHydration = rememberDetailFolderHydration(
        host = host,
        folderId = folder?.id,
        fallbackErrorMessage = stringResource(R.string.outfits_load_contents_failed),
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_outfits"),
    ) {
        if (selectionState.isDetailHydrating || (folderId != null && folder == null)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (folder == null) {
            val wornCount = remember(wornWearables, wornAttachmentIds) {
                wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
            }
            val myOutfitsId = host.session.myOutfitsFolderId()
            val savedCount = remember(inv, myOutfitsId) {
                inv.collectPersonalOutfitsTree(myOutfitsId).wearableOutfitFolders.size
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
        val itemCountText = if (items.isEmpty() && !folderHydration.isLoaded && (folderHydration.isLoading || folderHydration.errorMessage != null)) {
            "—"
        } else {
            LocaleFormatters.formatInteger(items.size)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                val cs = MaterialTheme.colorScheme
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
                        value = itemCountText,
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
                    } else if (folderHydration.isLoading) {
                        ThemedHorizontalDivider()
                        SkeletonDetail(modifier = Modifier.fillMaxWidth())
                    } else if (folderHydration.errorMessage != null) {
                        ThemedHorizontalDivider()
                        Text(
                            text = folderHydration.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier.testTag("detail_outfit_hydration_error"),
                        )
                        ThemedButton(
                            onClick = folderHydration.retry,
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_outfit_retry"),
                        ) {
                            Text(stringResource(R.string.action_retry))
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
                        if (!canMutateOutfit) return@ThemedButton
                        isLocalOutfitActionBusy = true
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitWearAction(folder.name, replace = true) {
                                    val res = host.session.wearOutfitFolderResult(folder.id, replace = true)
                                    if (res.isSuccess) {
                                        host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                    }
                                    res
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                isLocalOutfitActionBusy = false
                            }
                        }
                    },
                    enabled = canMutateOutfit,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_wear"),
                ) {
                    Text(stringResource(R.string.split_detail_outfit_action_wear))
                }
                ThemedButton(
                    onClick = {
                        if (!canMutateOutfit) return@ThemedButton
                        isLocalOutfitActionBusy = true
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitWearAction(folder.name, replace = false) {
                                    val res = host.session.wearOutfitFolderResult(folder.id, replace = false)
                                    if (res.isSuccess) {
                                        host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                    }
                                    res
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                isLocalOutfitActionBusy = false
                            }
                        }
                    },
                    enabled = canMutateOutfit,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_add"),
                ) {
                    Text(stringResource(R.string.split_detail_outfit_action_add))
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
                        if (!canMutateOutfit) return@ThemedButton
                        isLocalOutfitActionBusy = true
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitRemoveAction(
                                    folderName = folder.name,
                                    fallbackSuccess = ctx.getString(
                                        R.string.outfits_remove_folder_success_fallback,
                                        folder.name,
                                    ),
                                    fallbackError = ctx.getString(
                                        R.string.outfits_remove_folder_failed_fallback,
                                        folder.name,
                                    ),
                                ) {
                                    host.session.removeOutfitFolderResult(folder.id)
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                isLocalOutfitActionBusy = false
                            }
                        }
                    },
                    enabled = canMutateOutfit,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_outfit_action_remove"),
                ) {
                    Text(stringResource(R.string.split_detail_outfit_action_remove))
                }
            }
        }
    }
}
