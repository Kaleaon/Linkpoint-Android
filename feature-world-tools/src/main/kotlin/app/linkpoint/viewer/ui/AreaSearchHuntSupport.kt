package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.HuntAreaSearchRequest
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.pinVendorToWishlist
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal data class AreaSearchHuntBannerState(
    val preset: HuntAreaSearchRequest?,
    val isApplied: Boolean,
    val onApply: () -> Unit,
    val onReset: () -> Unit,
    val clearPreset: () -> Unit,
)

@Composable
internal fun rememberAreaSearchHuntBannerState(
    host: ViewerHost,
    armedHuntSearch: HuntAreaSearchRequest?,
    currentQueryText: () -> String,
    currentFilterDraft: () -> AreaSearchFilterDraft,
    onSetQueryText: (String) -> Unit,
    onSetFilterDraft: (AreaSearchFilterDraft) -> Unit,
    onResetStructuredFilters: () -> Unit,
): AreaSearchHuntBannerState {
    var lastHandledNonce by remember { mutableLongStateOf(0L) }
    var appliedPreset by remember { mutableStateOf<HuntAreaSearchRequest?>(null) }
    var pendingPreset by remember { mutableStateOf<HuntAreaSearchRequest?>(null) }

    val clearPreset: () -> Unit = {
        appliedPreset = null
        pendingPreset = null
        host.hopItineraryController.clearArmedHuntSearch()
    }

    LaunchedEffect(armedHuntSearch) {
        if (armedHuntSearch == null) {
            appliedPreset = null
            pendingPreset = null
            return@LaunchedEffect
        }
        if (armedHuntSearch.requestNonce == lastHandledNonce) return@LaunchedEffect
        lastHandledNonce = armedHuntSearch.requestNonce
        val hasCustomUserFilters = appliedPreset == null &&
            hasUserTypedAreaSearchFilters(currentQueryText(), currentFilterDraft())
        if (armedHuntSearch.explicitTrigger || !hasCustomUserFilters) {
            onSetQueryText(armedHuntSearch.keyword)
            onSetFilterDraft(applyHuntPresetToFilterDraft(currentFilterDraft(), armedHuntSearch))
            appliedPreset = armedHuntSearch
            pendingPreset = null
        } else {
            pendingPreset = armedHuntSearch
        }
    }

    val activeBannerPreset = pendingPreset ?: appliedPreset
    val isApplied = pendingPreset == null && appliedPreset != null
    return AreaSearchHuntBannerState(
        preset = activeBannerPreset,
        isApplied = isApplied,
        onApply = {
            val target = activeBannerPreset ?: return@AreaSearchHuntBannerState
            onSetQueryText(target.keyword)
            onSetFilterDraft(applyHuntPresetToFilterDraft(currentFilterDraft(), target))
            appliedPreset = target
            pendingPreset = null
        },
        onReset = {
            if (isApplied) {
                onSetQueryText("")
                onResetStructuredFilters()
            }
            clearPreset()
        },
        clearPreset = clearPreset,
    )
}

internal fun pinAreaSearchObjectToWishlist(
    host: ViewerHost,
    hopItineraryState: HopItineraryUiState,
    displayName: String,
    item: AreaSearchItem,
) {
    val activeItinerary = hopItineraryState.activeItinerary
    val activeHuntStop = hopItineraryState.activeDisplayStop
    val matchesHunt = activeItinerary != null &&
        activeHuntStop != null &&
        matchesActiveHuntStop(displayName, item.salePrice, activeHuntStop)
    val _ = host.pinVendorToWishlist(
        title = displayName,
        creatorName = item.creatorName ?: item.ownerName.orEmpty(),
        priceLinden = item.salePrice,
        worldX = item.worldPos.x,
        worldY = item.worldPos.y,
        worldZ = item.worldPos.z,
        vendorObjectId = item.fullId?.toString(),
        saleEndsAtMs = activeHuntStop?.eventEndsAtMs ?: activeItinerary?.eventEndsAtMs,
        linkedHuntStopId = activeHuntStop?.id?.takeIf { matchesHunt },
    )
    if (matchesHunt) {
        host.hopItineraryController.markStopPrizeClaimed(
            itineraryId = activeItinerary.id,
            stopId = activeHuntStop.id,
            claimed = true,
        )
    }
}

/**
 * Returns `true` when the user has entered custom Area Search text or structured filters
 * that should not be silently overwritten by a passive hunt arrival.
 */
internal fun hasUserTypedAreaSearchFilters(
    queryText: String,
    filterDraft: AreaSearchFilterDraft,
): Boolean = queryText.isNotBlank() ||
    filterDraft.descriptionQuery.isNotBlank() ||
    filterDraft.ownerQuery.isNotBlank() ||
    filterDraft.creatorQuery.isNotBlank() ||
    filterDraft.groupQuery.isNotBlank() ||
    filterDraft.minSalePriceText.isNotBlank() ||
    filterDraft.maxSalePriceText.isNotBlank() ||
    filterDraft.onlyForSale

/**
 * Returns `true` when an in-world object's [itemName] and [salePrice] match the active hunt [stop]'s
 * hidden-prim keyword (if specified) and max price limit (if specified).
 */
internal fun matchesActiveHuntStop(
    itemName: String,
    salePrice: Int,
    stop: HopItineraryStop,
): Boolean {
    val maxPrice = stop.maxPriceLinden
    if (maxPrice != null && salePrice > maxPrice) return false
    val keyword = stop.primSearchKeyword?.trim().orEmpty()
    if (keyword.isNotEmpty() && !itemName.contains(keyword, ignoreCase = true)) {
        return false
    }
    return true
}

/**
 * Builds the [AreaSearchFilterDraft] for an auto-armed [HuntAreaSearchRequest], enabling the
 * for-sale filter and applying any max L$ price cap while preserving unrelated settings.
 */
internal fun applyHuntPresetToFilterDraft(
    current: AreaSearchFilterDraft,
    preset: HuntAreaSearchRequest,
): AreaSearchFilterDraft = current.copy(
    onlyForSale = true,
    minSalePriceText = "",
    maxSalePriceText = preset.maxPriceLinden?.takeIf { it >= 0 }?.toString().orEmpty(),
)

/**
 * Compact banner rendered in [AreaSearchPanel] when a hunt stop has auto-armed filters (showing
 * active filter chips + a one-tap Reset button) or when a hunt stop is pending application because
 * the user already typed custom filters.
 */
@Composable
internal fun AreaSearchHuntArmedBanner(
    preset: HuntAreaSearchRequest,
    isApplied: Boolean,
    onApply: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        borderColor = cs.primary,
        modifier = modifier
            .fillMaxWidth()
            .testTag(if (isApplied) "area_search_hunt_armed_banner" else "area_search_hunt_pending_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        if (isApplied) {
                            FeatureWorldToolsR.string.world_area_search_hunt_armed_title
                        } else {
                            FeatureWorldToolsR.string.world_area_search_hunt_pending_title
                        },
                        preset.stopTitle,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onReset,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("area_search_hunt_reset"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_area_search_hunt_reset_action))
                }
            }
            preset.clueText?.takeIf { it.isNotBlank() }?.let { clue ->
                Text(
                    text = clue,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = look.densityTokens.compactSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
            ) {
                if (preset.keyword.isNotBlank()) {
                    ThemedChip(
                        label = preset.keyword,
                        active = isApplied,
                        onClick = {},
                        modifier = Modifier.testTag("area_search_hunt_chip_keyword"),
                    )
                }
                ThemedChip(
                    label = stringResource(UiComponentsR.string.inventory_properties_for_sale),
                    active = isApplied,
                    onClick = {},
                    modifier = Modifier.testTag("area_search_hunt_chip_for_sale"),
                )
                preset.maxPriceLinden?.let { cap ->
                    ThemedChip(
                        label = stringResource(
                            FeatureWorldToolsR.string.world_area_search_hunt_max_price_chip,
                            LocaleFormatters.formatLinden(cap),
                        ),
                        active = isApplied,
                        onClick = {},
                        modifier = Modifier.testTag("area_search_hunt_chip_max_price"),
                    )
                }
                if (!isApplied) {
                    ThemedButton(
                        onClick = onApply,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_hunt_apply"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.world_area_search_hunt_apply_action))
                    }
                }
            }
        }
    }
}
