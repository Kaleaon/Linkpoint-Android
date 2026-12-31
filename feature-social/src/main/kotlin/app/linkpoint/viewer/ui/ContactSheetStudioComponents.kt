package app.linkpoint.viewer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasBounds
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun ContactSheetControlsPanel(
    preset: TurnaroundPreset,
    tiles: List<ContactSheetTile>,
    showAngleLabels: Boolean,
    transparentCutout: Boolean,
    chromaKeyAvailable: Boolean,
    includePostcardFooter: Boolean,
    swapSourceIndex: Int?,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    controlsEnabled: Boolean,
    onSelectPreset: (TurnaroundPreset) -> Unit,
    onShowAngleLabelsChange: (Boolean) -> Unit,
    onTransparentCutoutChange: (Boolean) -> Unit,
    onIncludePostcardFooterChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (swapSourceIndex != null) {
        val swapLabel = tiles.getOrNull(swapSourceIndex)?.label.orEmpty()
        Text(
            text = stringResource(FeatureSocialR.string.contact_sheet_swap_pick_prompt, swapLabel),
            style = MaterialTheme.typography.bodySmall,
            color = cs.primary,
            modifier = Modifier
                .linkpointPoliteStatus()
                .testTag("contact_sheet_swap_prompt"),
        )
    }

    // Segmented grid layout chips: 2x2 Grid | 3x2 Vendor | 4x2 360°
    ContactSheetGridSelectorRow(
        selectedPreset = preset,
        enabled = controlsEnabled,
        onSelectPreset = onSelectPreset,
    )

    // Rounded surface card with styling switches
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedSwitchRow(
                title = stringResource(ViewerResourceBridge.stringResByName("contact_sheet_switch_angle_labels", "Angle Labels")),
                checked = showAngleLabels,
                enabled = controlsEnabled,
                onCheckedChange = onShowAngleLabelsChange,
                modifier = Modifier.testTag("contact_sheet_switch_angle_labels"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.contact_sheet_switch_transparent_cutout),
                summary = if (chromaKeyAvailable) {
                    null
                } else {
                    stringResource(FeatureSocialR.string.contact_sheet_switch_transparent_cutout_hint)
                },
                checked = chromaKeyAvailable && transparentCutout,
                enabled = controlsEnabled && chromaKeyAvailable,
                onCheckedChange = onTransparentCutoutChange,
                modifier = Modifier.testTag("contact_sheet_switch_transparent_cutout"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.contact_sheet_switch_postcard_footer),
                checked = includePostcardFooter,
                enabled = controlsEnabled,
                onCheckedChange = onIncludePostcardFooterChange,
                modifier = Modifier.testTag("contact_sheet_switch_postcard_footer"),
            )
        }
    }

    if (!inlineStatus.isNullOrBlank()) {
        ThemedInlineStatusBanner(
            message = inlineStatus,
            tone = if (inlineStatusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
            icon = if (inlineStatusIsError) {
                LinkpointIcons.Status.BadgeAlert
            } else {
                LinkpointIcons.Status.CheckCircle
            },
            modifier = Modifier.testTag("contact_sheet_inline_status"),
        )
    }
}

private const val CONTACT_SHEET_TILE_ASPECT_RATIO = 0.82f
const val CONTACT_SHEET_GRID_COMPACT_HEIGHT_FRACTION = 0.60f
val CONTACT_SHEET_GRID_COMPACT_MIN_HEIGHT = 160.dp

fun resolveContactSheetBackdropColor(
    studioBackdrop: StudioBackdropMode,
    colorScheme: ColorScheme,
): Color = if (studioBackdrop.overridesWorldSky) {
    Color(studioBackdrop.clearR, studioBackdrop.clearG, studioBackdrop.clearB)
} else {
    colorScheme.surfaceContainerHighest
}

fun resolveContactSheetEmptySlotTextColor(
    backdropColor: Color,
    colorScheme: ColorScheme,
    highContrast: Boolean,
): Color = ColorContrast.bestOnColor(
    container = backdropColor,
    preferred = colorScheme.onSurfaceVariant,
    alternate = colorScheme.onSurface,
    minRatio = ColorContrast.textFloor(highContrast),
)

@Composable
fun ContactSheetGridPreview(
    tiles: List<ContactSheetTile>,
    preset: TurnaroundPreset,
    studioBackdrop: StudioBackdropMode,
    showAngleLabels: Boolean,
    selectedTileIndex: Int,
    swapSourceIndex: Int?,
    retakingTileIndex: Int?,
    controlsEnabled: Boolean,
    onTileTap: (Int) -> Unit,
    onRetakeTile: (Int) -> Unit,
    onToggleSwapTile: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val swapSourceStateDesc = stringResource(ViewerResourceBridge.stringResByName("contact_sheet_swap_source_state", "Selected to swap"))
    val cols = preset.columns.coerceAtLeast(1)
    val rows = preset.rows.coerceAtLeast(1)
    val backdropColor = resolveContactSheetBackdropColor(
        studioBackdrop = studioBackdrop,
        colorScheme = cs,
    )
    val emptySlotTextColor = resolveContactSheetEmptySlotTextColor(
        backdropColor = backdropColor,
        colorScheme = cs,
        highContrast = look.highContrast,
    )
    val ambientLayout = LocalWindowLayoutClass.current
    val effectiveWindowHeightDp = if (ambientLayout != WindowLayoutClass.DEFAULT) {
        ambientLayout.heightDp.dp
    } else {
        currentLinkpointWindowClass().heightDp.dp
    }
    val gridBounds = resolveViewportBoundedCanvasBounds(
        windowHeightDp = effectiveWindowHeightDp,
        aspectRatio = (cols * CONTACT_SHEET_TILE_ASPECT_RATIO) / rows,
        compactHeightFraction = CONTACT_SHEET_GRID_COMPACT_HEIGHT_FRACTION,
        minHeight = CONTACT_SHEET_GRID_COMPACT_MIN_HEIGHT,
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = backdropColor,
                modifier = Modifier
                    .then(
                        if (gridBounds.isBounded) {
                            Modifier.widthIn(max = gridBounds.maxWidth)
                        } else {
                            Modifier
                        },
                    )
                    .fillMaxWidth()
                    .testTag("contact_sheet_grid"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                val gridGap = densityTokens.microSpacing / 2
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(gridGap),
                ) {
                    for (r in 0 until rows) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gridGap),
                        ) {
                            for (c in 0 until cols) {
                                val slotIndex = r * cols + c
                                val tile = tiles.getOrNull(slotIndex)
                                val isSelected = tile != null && slotIndex == selectedTileIndex
                                val isSwapSource = tile != null && slotIndex == swapSourceIndex
                                val isRetakingThis = retakingTileIndex == slotIndex
                                val tileInteractionSource = remember(slotIndex) { MutableInteractionSource() }
                                val cellModifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(CONTACT_SHEET_TILE_ASPECT_RATIO)
                                    .background(backdropColor)
                                    .then(
                                        if (isSelected || isSwapSource) {
                                            Modifier.themedBorder(
                                                width = look.emphasisBorderWidth(2.dp),
                                                color = if (isSwapSource) contentCs.tertiary else contentCs.primary,
                                                shape = look.tileShape,
                                                containerColor = backdropColor,
                                                allowOnTonal = true,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .linkpointFocusRingIndicator(
                                        interactionSource = tileInteractionSource,
                                        shape = look.tileShape,
                                    )
                                    .clickable(
                                        interactionSource = tileInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = tile != null && controlsEnabled,
                                        role = Role.Button,
                                    ) {
                                        onTileTap(slotIndex)
                                    }
                                    .semantics {
                                        if (tile != null) {
                                            selected = isSelected
                                            if (isSwapSource) {
                                                stateDescription = swapSourceStateDesc
                                            }
                                        }
                                    }
                                    .testTag("contact_sheet_tile_$slotIndex")

                                Box(modifier = cellModifier) {
                                    if (tile != null && !tile.bitmap.isRecycled) {
                                        val imageBitmap = remember(tile.bitmap) { tile.bitmap.asImageBitmap() }
                                        Image(
                                            bitmap = imageBitmap,
                                            contentDescription = tile.label,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = stringResource(FeatureSocialR.string.contact_sheet_empty_slot),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = emptySlotTextColor,
                                            )
                                        }
                                    }

                                    if (showAngleLabels && tile != null) {
                                        val badgeAlignment = if (c == cols - 1 && cols > 1) {
                                            Alignment.TopEnd
                                        } else {
                                            Alignment.TopStart
                                        }
                                        ThemedSurface(
                                            role = ThemedSurfaceRole.BADGE,
                                            shape = look.tileShape,
                                            containerColor = if (isSelected) {
                                                contentCs.primaryContainer
                                            } else {
                                                contentCs.hudOverlaySurface(look)
                                            },
                                            useDefaultBorder = false,
                                            modifier = Modifier
                                                .align(badgeAlignment)
                                                .padding(densityTokens.microSpacing)
                                                .testTag("contact_sheet_tile_label_$slotIndex"),
                                        ) {
                                            Text(
                                                text = tile.label,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = if (isSelected) contentCs.onPrimaryContainer else contentCs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(
                                                    horizontal = densityTokens.hudChipHorizontalPadding,
                                                    vertical = 2.dp,
                                                ),
                                            )
                                        }
                                    }

                                    if (isSwapSource && !isRetakingThis) {
                                        ThemedSurface(
                                            role = ThemedSurfaceRole.BADGE,
                                            containerColor = contentCs.tertiaryContainer,
                                            borderColor = contentCs.tertiary,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(densityTokens.microSpacing)
                                                .testTag("contact_sheet_tile_swap_badge_$slotIndex"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.MoveObject,
                                                contentDescription = null,
                                                tint = contentCs.onTertiaryContainer,
                                                modifier = Modifier
                                                    .padding(densityTokens.microSpacing)
                                                    .size(14.dp),
                                            )
                                        }
                                    }

                                    if (isRetakingThis) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(contentCs.hudOverlaySurface(look)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            LinkpointLoadingState(
                                                layout = LinkpointLoadingLayout.Inline,
                                                size = 24.dp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        ContactSheetSelectedTileActionBar(
            tiles = tiles,
            selectedTileIndex = selectedTileIndex,
            swapSourceIndex = swapSourceIndex,
            retakingTileIndex = retakingTileIndex,
            controlsEnabled = controlsEnabled,
            onRetakeTile = onRetakeTile,
            onToggleSwapTile = onToggleSwapTile,
        )
    }
}

@Composable
fun ContactSheetSelectedTileActionBar(
    tiles: List<ContactSheetTile>,
    selectedTileIndex: Int,
    swapSourceIndex: Int?,
    retakingTileIndex: Int?,
    controlsEnabled: Boolean,
    onRetakeTile: (Int) -> Unit,
    onToggleSwapTile: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tiles.isEmpty() || selectedTileIndex !in tiles.indices) return
    val densityTokens = LocalLinkpointDensity.current
    val isSwapSource = swapSourceIndex == selectedTileIndex
    val isRetakingSelected = retakingTileIndex == selectedTileIndex
    val swapSourceStateDesc = stringResource(ViewerResourceBridge.stringResByName("contact_sheet_swap_source_state", "Selected to swap"))
    val retakeLabel = if (isRetakingSelected) {
        stringResource(FeatureSocialR.string.contact_sheet_retaking_angle)
    } else {
        stringResource(FeatureSocialR.string.contact_sheet_retake_angle)
    }
    val swapLabel = stringResource(FeatureSocialR.string.contact_sheet_swap_angle)

    val actions = buildList {
        add(
            AdaptiveCardButtonAction(
                label = retakeLabel,
                onClick = { onRetakeTile(selectedTileIndex) },
                icon = LinkpointIcons.Action.Refresh,
                enabled = controlsEnabled,
                variant = ThemedButtonVariant.TONAL,
                testTag = "contact_sheet_retake_tile_$selectedTileIndex",
            ),
        )
        if (tiles.size > 1) {
            add(
                AdaptiveCardButtonAction(
                    label = swapLabel,
                    onClick = { onToggleSwapTile(selectedTileIndex) },
                    icon = LinkpointIcons.Action.MoveObject,
                    enabled = controlsEnabled,
                    variant = if (isSwapSource) {
                        ThemedButtonVariant.PRIMARY
                    } else {
                        ThemedButtonVariant.OUTLINED
                    },
                    selected = isSwapSource,
                    stateDescription = if (isSwapSource) swapSourceStateDesc else null,
                    testTag = "contact_sheet_swap_tile_$selectedTileIndex",
                ),
            )
        }
    }

    AdaptiveCardActionBar(
        actions = actions,
        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
        horizontalSpacing = densityTokens.compactSpacing,
        verticalSpacing = densityTokens.compactSpacing,
        modifier = modifier
            .fillMaxWidth()
            .testTag("contact_sheet_selected_tile_actions"),
    )
}

@Composable
fun ContactSheetGridSelectorRow(
    selectedPreset: TurnaroundPreset,
    enabled: Boolean,
    onSelectPreset: (TurnaroundPreset) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalSpacing = densityTokens.compactSpacing,
        verticalSpacing = densityTokens.compactSpacing,
    ) {
        for (preset in TurnaroundPreset.entries) {
            val isSelected = preset == selectedPreset
            val labelRes = when (preset) {
                TurnaroundPreset.LOOKBOOK_4 -> FeatureSocialR.string.contact_sheet_grid_2x2
                TurnaroundPreset.VENDOR_6 -> FeatureSocialR.string.contact_sheet_grid_3x2
                TurnaroundPreset.ORBIT_360_8 -> FeatureSocialR.string.contact_sheet_grid_4x2
            }
            ThemedSurface(
                onClick = { if (enabled) onSelectPreset(preset) },
                enabled = enabled,
                role = ThemedSurfaceRole.TILE,
                containerColor = if (isSelected) {
                    cs.primaryContainer
                } else {
                    cs.surfaceContainerHigh
                },
                borderColor = if (isSelected) cs.primary else null,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        this.role = Role.RadioButton
                        selected = isSelected
                    }
                    .testTag("contact_sheet_grid_${preset.name.lowercase()}"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Box(
                    modifier = Modifier.padding(
                        horizontal = densityTokens.cardPadding,
                        vertical = densityTokens.rowVerticalPadding,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = if (isSelected) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
