package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant

@Composable
fun ActiveOutfitHeroCard(
    host: ViewerHost,
    activeOutfitTitle: String,
    totalCurrentlyWorn: Int,
    wornHudCount: Int,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    hasDetachableAttachments: Boolean,
    canSaveInPlace: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    loading: Boolean,
    status: OutfitStatusMessage?,
    syncState: AppearanceSyncState,
    onRefresh: () -> Unit,
    onSaveAs: () -> Unit,
    onDetachAll: () -> Unit,
    onResetSkeleton: () -> Unit,
    onSaveInPlace: () -> Unit,
    onOpenDockedSwitcher: () -> Unit,
    onOpenLayerManager: () -> Unit,
    onRebake: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("outfits_active_hero_card"),
        accentBarColor = cs.primary,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = contentCs.primaryContainer,
                            modifier = Modifier.testTag("outfits_hero_active_badge"),
                        ) {
                            Text(
                                text = stringResource(InventoryR.string.settings_outfits_hero_active_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = contentCs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = activeOutfitTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("outfits_hero_title"),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = pluralStringResource(
                                InventoryR.plurals.settings_outfits_hero_worn_count,
                                totalCurrentlyWorn,
                                totalCurrentlyWorn,
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("outfits_hero_worn_count"),
                        )
                        Text(
                            text = pluralStringResource(InventoryR.plurals.settings_outfits_hero_hud_count, wornHudCount, wornHudCount),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = if (wornHudCount > 0) contentCs.primary else contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("outfits_hero_hud_count"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onRefresh,
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                        ).testTag("outfits_refresh_button"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(UiComponentsR.string.world_outfits_refresh_cd),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    label = stringResource(UiComponentsR.string.outfits_save_as),
                    icon = LinkpointIcons.Action.Save,
                    active = true,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(UiComponentsR.string.outfits_save_as_cd),
                    onClick = onSaveAs,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_as_button"),
                )
                ThemedChip(
                    label = stringResource(InventoryR.string.outfits_detach_all),
                    icon = LinkpointIcons.Action.Decrease,
                    enabled = isConnected && hasDetachableAttachments && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(InventoryR.string.outfits_detach_all),
                    onClick = onDetachAll,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_detach_all_button"),
                )
                ThemedChip(
                    label = stringResource(InventoryR.string.settings_outfits_hero_reset_skeleton),
                    icon = LinkpointIcons.Avatar.Stand,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(InventoryR.string.settings_outfits_hero_reset_skeleton_cd),
                    onClick = onResetSkeleton,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_reset_skeleton_button"),
                )
                ThemedChip(
                    label = stringResource(UiComponentsR.string.outfits_save_in_place),
                    icon = LinkpointIcons.Action.Save,
                    enabled = canSaveInPlace,
                    accessibilityLabel = stringResource(InventoryR.string.outfits_save_in_place_cd),
                    onClick = onSaveInPlace,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_in_place_button"),
                )
                ThemedChip(
                    label = stringResource(InventoryR.string.outfits_open_docked_switcher),
                    icon = LinkpointIcons.Layout.Workspace,
                    accessibilityLabel = stringResource(InventoryR.string.outfits_open_docked_switcher_cd),
                    onClick = onOpenDockedSwitcher,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_open_docked_switcher_button"),
                )
                ThemedChip(
                    label = stringResource(UiComponentsR.string.bom_layer_cat_bom),
                    icon = LinkpointIcons.Layout.Layers,
                    accessibilityLabel = stringResource(InventoryR.string.bom_layer_open_manager_cd),
                    onClick = onOpenLayerManager,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_tab_layers"),
                )
            }

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                accessibilityLabel = stringResource(UiComponentsR.string.world_outfit_lookbook_search_cd),
                placeholder = { Text(stringResource(UiComponentsR.string.outfits_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        LinkpointIcons.Action.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon =
                if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("outfits_search_clear"),
                        ) {
                            Icon(
                                LinkpointIcons.Action.Close,
                                contentDescription = stringResource(UiComponentsR.string.outfits_search_clear_cd),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput).testTag("outfits_search_field"),
            )
            if (loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.linkpointPoliteStatus(
                        stringResource(InventoryR.string.settings_outfits_appearance_syncing_outfit_folders),
                        mergeDescendants = true,
                    ),
                ) {
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                    Text(
                        stringResource(InventoryR.string.settings_outfits_appearance_syncing_outfit_folders),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            status?.let { message ->
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (message.isError) contentCs.error else contentCs.primary,
                    modifier = Modifier
                        .then(
                            if (message.isError) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        ).testTag("outfits_status_banner"),
                )
            }
            AppearanceSyncStatusBanner(
                syncState = syncState,
                onRebake = onRebake,
            )
        }
    }
}
