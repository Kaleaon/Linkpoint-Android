package app.linkpoint.viewer.ui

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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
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
import app.linkpoint.feature.inventory.R as FeatureInventoryR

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
    canCopyList: Boolean = totalCurrentlyWorn > 0,
    onCopyList: (() -> Unit)? = null,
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
                                text = stringResource(FeatureInventoryR.string.settings_outfits_hero_active_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = contentCs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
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
                                ViewerResourceBridge.pluralResByName("settings_outfits_hero_worn_count", "%1\$d worn", "%1\$d worn"),
                                totalCurrentlyWorn,
                                totalCurrentlyWorn,
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("outfits_hero_worn_count"),
                        )
                        Text(
                            text = pluralStringResource(ViewerResourceBridge.pluralResByName("settings_outfits_hero_hud_count", "%1\$d HUD", "%1\$d HUDs"), wornHudCount, wornHudCount),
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
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_outfits_refresh_cd", "Refresh outfits")),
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
                    label = stringResource(ViewerResourceBridge.stringResByName("outfits_save_as", "Save As")),
                    icon = LinkpointIcons.Action.Save,
                    active = true,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_save_as_cd", "Save current outfit as a new folder")),
                    onClick = onSaveAs,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_as_button"),
                )
                ThemedChip(
                    label = stringResource(FeatureInventoryR.string.outfits_detach_all),
                    icon = LinkpointIcons.Action.Decrease,
                    enabled = isConnected && hasDetachableAttachments && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_detach_all),
                    onClick = onDetachAll,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_detach_all_button"),
                )
                ThemedChip(
                    label = stringResource(FeatureInventoryR.string.settings_outfits_hero_reset_skeleton),
                    icon = LinkpointIcons.Avatar.Stand,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.settings_outfits_hero_reset_skeleton_cd),
                    onClick = onResetSkeleton,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_reset_skeleton_button"),
                )
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("outfits_save_in_place", "Save")),
                    icon = LinkpointIcons.Action.Save,
                    enabled = canSaveInPlace,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_save_in_place_cd),
                    onClick = onSaveInPlace,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_in_place_button"),
                )
                ThemedChip(
                    label = stringResource(FeatureInventoryR.string.outfits_open_docked_switcher),
                    icon = LinkpointIcons.Layout.Workspace,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_open_docked_switcher_cd),
                    onClick = onOpenDockedSwitcher,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_open_docked_switcher_button"),
                )
                ThemedChip(
                    label = stringResource(FeatureInventoryR.string.bom_layer_cat_bom),
                    icon = LinkpointIcons.Layout.Layers,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.bom_layer_open_manager_cd),
                    onClick = onOpenLayerManager,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_tab_layers"),
                )
                if (onCopyList != null) {
                    ThemedChip(
                        label = stringResource(FeatureInventoryR.string.outfits_action_copy_list),
                        icon = LinkpointIcons.Action.Copy,
                        enabled = canCopyList,
                        accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_action_copy_list_cd),
                        onClick = onCopyList,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_hero_copy_list_button"),
                    )
                }
            }

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("world_outfit_lookbook_search_cd", "Search outfits")),
                placeholder = { Text(stringResource(ViewerResourceBridge.stringResByName("outfits_search_placeholder", "Search outfits & worn items…"))) },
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
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("outfits_search_clear_cd", "Clear outfit search")),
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
                        stringResource(FeatureInventoryR.string.settings_outfits_appearance_syncing_outfit_folders),
                        mergeDescendants = true,
                    ),
                ) {
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                    Text(
                        stringResource(FeatureInventoryR.string.settings_outfits_appearance_syncing_outfit_folders),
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
