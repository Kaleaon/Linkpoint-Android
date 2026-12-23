package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewInAr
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant

@Composable
internal fun ActiveOutfitHeroCard(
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
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = MaterialTheme.shapes.extraSmall,
                            containerColor = cs.primaryContainer,
                            modifier = Modifier.testTag("outfits_hero_active_badge"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_outfits_hero_active_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = activeOutfitTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("outfits_hero_title"),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.settings_outfits_hero_worn_count,
                                totalCurrentlyWorn,
                                totalCurrentlyWorn,
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("outfits_hero_worn_count"),
                        )
                        Text(
                            text = pluralStringResource(R.plurals.settings_outfits_hero_hud_count, wornHudCount, wornHudCount),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = if (wornHudCount > 0) cs.primary else cs.onSurfaceVariant,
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
                        Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.world_outfits_refresh_cd),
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
                ThemedHudChip(
                    label = stringResource(R.string.outfits_save_as),
                    icon = Icons.Filled.SaveAs,
                    active = true,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(R.string.outfits_save_as_cd),
                    onClick = onSaveAs,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_as_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.outfits_detach_all),
                    icon = Icons.Filled.RemoveCircleOutline,
                    enabled = isConnected && hasDetachableAttachments && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(R.string.outfits_detach_all),
                    onClick = onDetachAll,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_detach_all_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.settings_outfits_hero_reset_skeleton),
                    icon = Icons.Filled.AccessibilityNew,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(R.string.settings_outfits_hero_reset_skeleton_cd),
                    onClick = onResetSkeleton,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_reset_skeleton_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.outfits_save_in_place),
                    icon = Icons.Filled.Save,
                    enabled = canSaveInPlace,
                    accessibilityLabel = stringResource(R.string.outfits_save_in_place_cd),
                    onClick = onSaveInPlace,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_in_place_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.outfits_open_docked_switcher),
                    icon = Icons.Filled.ViewInAr,
                    accessibilityLabel = stringResource(R.string.outfits_open_docked_switcher_cd),
                    onClick = onOpenDockedSwitcher,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_open_docked_switcher_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.bom_layer_cat_bom),
                    icon = Icons.Filled.Layers,
                    accessibilityLabel = stringResource(R.string.bom_layer_open_manager_cd),
                    onClick = onOpenLayerManager,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_tab_layers"),
                )
            }

            ThemedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.outfits_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Search,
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
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.outfits_search_clear_cd),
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
                        stringResource(R.string.settings_outfits_appearance_syncing_outfit_folders),
                        mergeDescendants = true,
                    ),
                ) {
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                    Text(
                        stringResource(R.string.settings_outfits_appearance_syncing_outfit_folders),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            status?.let { message ->
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (message.isError) cs.error else cs.primary,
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
