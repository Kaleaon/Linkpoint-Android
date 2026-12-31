package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun AppearanceEditorHoverHeightPanel(
    hoverHeight: Float,
    activeLocale: java.util.Locale,
    onSetHoverHeight: (Float, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedToolPanel(
        title = stringResource(R.string.appearance_grid_hover_title),
        subtitle = stringResource(R.string.appearance_grid_hover_subtitle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = LocaleFormatters.formatSignedMeters(hoverHeight, locale = activeLocale),
                style = MaterialTheme.typography.headlineSmall,
                color = cs.primary,
                modifier = Modifier.testTag("shape_hover_value"),
            )
            ThemedButton(
                onClick = { onSetHoverHeight(0f, true) },
                enabled = abs(hoverHeight) > 0.004f,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_hover_reset"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.world_quick_prefs_reset_0_00m))
            }
        }
        ThemedLabeledSlider(
            label = stringResource(R.string.appearance_grid_hover_title),
            value = hoverHeight.coerceIn(-2.0f, 2.0f),
            onValueChange = { next ->
                val snapped = if (abs(next) < 0.015f) 0f else next
                onSetHoverHeight(snapped, false)
            },
            valueRange = -2.0f..2.0f,
            unit = SliderValueUnit.METERS,
            valueFormatter = { LocaleFormatters.formatSignedMeters(it, locale = activeLocale) },
            showHeader = false,
            sliderModifier = Modifier.testTag("shape_hover_slider"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.appearance_grid_hover_min),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.appearance_grid_hover_max),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        AdaptiveActionButtonGroup(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
            verticalAlignment = Alignment.CenterVertically,
        ) { buttonModifier ->
            ThemedButton(
                onClick = { onSetHoverHeight(hoverHeight - 0.01f, true) },
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_hover_minus"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Decrease,
                    contentDescription = stringResource(R.string.hover_height_decrease_cd),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.appearance_grid_hover_step_minus))
            }
            ThemedButton(
                onClick = { onSetHoverHeight(hoverHeight + 0.01f, true) },
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_hover_plus"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = stringResource(R.string.hover_height_increase_cd),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.appearance_grid_hover_step_plus))
            }
        }
    }
}

@Composable
internal fun AppearanceEditorPhysicsGroupCard(
    host: ViewerHost,
    selfId: UUID,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: AppearanceDraftState,
    activeWearable: LLWearable?,
    params: ByteArray,
    category: String,
    sliders: List<ShapeSliderSpec>,
    isExpanded: Boolean,
    enabled: Boolean,
    onToggleExpanded: () -> Unit,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("appearance_physics_group_$category"),
    ) {
        val frostedCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedClickableSurface(
                onClick = onToggleExpanded,
                shape = LocalLinkpointLook.current.tileShape,
                color = frostedCs.surfaceContainer,
                contentColor = frostedCs.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("appearance_physics_group_header_$category"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(
                            LocalLinkpointLook.current.densityTokens.microSpacing,
                        ),
                    ) {
                        Text(
                            text = shapeCategoryLabel(category),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = frostedCs.onSurface,
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.settings_outfits_appearance_physics_slider_count,
                                sliders.size,
                                sliders.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = frostedCs.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (isExpanded) {
                            LinkpointIcons.Nav.ChevronUp
                        } else {
                            LinkpointIcons.Nav.ChevronDown
                        },
                        contentDescription = stringResource(
                            if (isExpanded) {
                                R.string.settings_outfits_appearance_physics_collapse_cd
                            } else {
                                R.string.settings_outfits_appearance_physics_expand_cd
                            },
                            shapeCategoryLabel(category),
                        ),
                        tint = frostedCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (isExpanded) {
                ThemedHorizontalDivider()
                Column(
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                    verticalArrangement = Arrangement.spacedBy(
                        LocalLinkpointLook.current.densityTokens.listSpacing,
                    ),
                ) {
                    for (spec in sliders) {
                        AppearanceVisualParamSlider(
                            host = host,
                            selfId = selfId,
                            selectedSlot = selectedSlot,
                            wornItemId = wornItemId,
                            editorState = editorState,
                            activeWearable = activeWearable,
                            params = params,
                            spec = spec,
                            enabled = enabled,
                            onStatusChanged = onStatusChanged,
                            onErrorCleared = onErrorCleared,
                        )
                    }
                }
            }
        }
    }
}

internal fun androidx.compose.foundation.lazy.LazyListScope.appearanceEditorTextureSlotsItems(
    host: ViewerHost,
    selectedSlot: WearableType,
    selectedSlotLabel: String,
    textureSlots: List<WearableTextureSlotSpec>,
    activeWearable: WearableAsset?,
    textureNameByAssetId: Map<UUID, String>,
    loadingPreviewSlots: Set<Int>,
    canEditTextures: Boolean,
    uiState: AppearanceEditorUiState,
) {
    if (textureSlots.isEmpty()) return
    item(key = "appearance_tex_title_${selectedSlot.code}") {
        ThemedSectionTitle(
            stringResource(R.string.settings_outfits_appearance_textures_section, selectedSlotLabel),
        )
    }
    item(key = "appearance_tex_card_${selectedSlot.code}") {
        AppearanceEditorTextureSlotsCard(
            host = host,
            textureSlots = textureSlots,
            activeWearable = activeWearable,
            textureNameByAssetId = textureNameByAssetId,
            loadingPreviewSlots = loadingPreviewSlots,
            canEditTextures = canEditTextures,
            onPickTexture = { slotSpec, currentTexId, hasTex ->
                uiState.manualTextureUuid = if (hasTex) currentTexId.toString() else ""
                uiState.pickingTextureSlot = slotSpec
            },
        )
    }
}
