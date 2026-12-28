package app.linkpoint.viewer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasBounds
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.world.ContactSheetTile

@Composable
internal fun ContactSheetControlsPanel(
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
            text = stringResource(R.string.contact_sheet_swap_pick_prompt, swapLabel),
            style = MaterialTheme.typography.bodySmall,
            color = cs.primary,
            modifier = Modifier.testTag("contact_sheet_swap_prompt"),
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
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedSwitchRow(
                title = stringResource(R.string.contact_sheet_switch_angle_labels),
                checked = showAngleLabels,
                enabled = controlsEnabled,
                onCheckedChange = onShowAngleLabelsChange,
                modifier = Modifier.testTag("contact_sheet_switch_angle_labels"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(R.string.contact_sheet_switch_transparent_cutout),
                summary = if (chromaKeyAvailable) {
                    null
                } else {
                    stringResource(R.string.contact_sheet_switch_transparent_cutout_hint)
                },
                checked = chromaKeyAvailable && transparentCutout,
                enabled = controlsEnabled && chromaKeyAvailable,
                onCheckedChange = onTransparentCutoutChange,
                modifier = Modifier.testTag("contact_sheet_switch_transparent_cutout"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(R.string.contact_sheet_switch_postcard_footer),
                checked = includePostcardFooter,
                enabled = controlsEnabled,
                onCheckedChange = onIncludePostcardFooterChange,
                modifier = Modifier.testTag("contact_sheet_switch_postcard_footer"),
            )
        }
    }

    if (!inlineStatus.isNullOrBlank()) {
        Text(
            text = inlineStatus,
            style = MaterialTheme.typography.bodySmall,
            color = if (inlineStatusIsError) cs.error else cs.primary,
            modifier = Modifier
                .fillMaxWidth()
                .linkpointPoliteStatus()
                .testTag("contact_sheet_inline_status"),
        )
    }
}

private const val CONTACT_SHEET_TILE_ASPECT_RATIO = 0.82f
internal const val CONTACT_SHEET_GRID_COMPACT_HEIGHT_FRACTION = 0.60f
internal val CONTACT_SHEET_GRID_COMPACT_MIN_HEIGHT = 160.dp

@Composable
internal fun ContactSheetGridPreview(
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
    val cols = preset.columns.coerceAtLeast(1)
    val rows = preset.rows.coerceAtLeast(1)
    val backdropColor = if (studioBackdrop.overridesWorldSky) {
        Color(studioBackdrop.clearR, studioBackdrop.clearG, studioBackdrop.clearB)
    } else {
        cs.surfaceContainerHighest
    }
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

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = MaterialTheme.shapes.medium,
            containerColor = backdropColor,
            borderColor = cs.outlineVariant,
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
                            val cellModifier = Modifier
                                .weight(1f)
                                .aspectRatio(CONTACT_SHEET_TILE_ASPECT_RATIO)
                                .background(backdropColor)
                                .then(
                                    if (isSelected || isSwapSource) {
                                        Modifier.themedBorder(
                                            width = 2.dp,
                                            color = if (isSwapSource) cs.tertiary else cs.primaryContainer,
                                            shape = MaterialTheme.shapes.extraSmall,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable(enabled = tile != null && controlsEnabled) {
                                    onTileTap(slotIndex)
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
                                            text = stringResource(R.string.contact_sheet_empty_slot),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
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
                                        shape = MaterialTheme.shapes.extraSmall,
                                        containerColor = if (isSelected) {
                                            cs.primaryContainer
                                        } else {
                                            cs.hudOverlaySurface(look)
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
                                            color = if (isSelected) cs.onPrimaryContainer else cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(
                                                horizontal = densityTokens.hudChipHorizontalPadding,
                                                vertical = 2.dp,
                                            ),
                                        )
                                    }
                                }

                                if (isRetakingThis) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(cs.hudOverlaySurface(look)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LinkpointLoadingState(
                                            layout = LinkpointLoadingLayout.Inline,
                                            size = 24.dp,
                                        )
                                    }
                                } else if (isSelected) {
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(
                                                horizontal = densityTokens.microSpacing,
                                                vertical = densityTokens.compactSpacing,
                                            ),
                                        horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ThemedSurface(
                                            onClick = { if (controlsEnabled) onRetakeTile(slotIndex) },
                                            enabled = controlsEnabled,
                                            role = ThemedSurfaceRole.BADGE,
                                            shape = CircleShape,
                                            containerColor = cs.hudOverlaySurface(look),
                                            borderColor = cs.primaryContainer,
                                            modifier = Modifier.testTag("contact_sheet_retake_tile_$slotIndex"),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(
                                                    horizontal = densityTokens.compactSpacing,
                                                    vertical = densityTokens.microSpacing,
                                                ),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(densityTokens.hudChipIconGap),
                                            ) {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.Refresh,
                                                    contentDescription = null,
                                                    tint = cs.primaryContainer,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    text = stringResource(R.string.contact_sheet_retake_angle),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = cs.onSurface,
                                                    maxLines = 1,
                                                )
                                            }
                                        }

                                        if (tiles.size > 1) {
                                            ThemedSurface(
                                                onClick = { if (controlsEnabled) onToggleSwapTile(slotIndex) },
                                                enabled = controlsEnabled,
                                                role = ThemedSurfaceRole.BADGE,
                                                shape = CircleShape,
                                                containerColor = if (isSwapSource) {
                                                    cs.tertiaryContainer
                                                } else {
                                                    cs.hudOverlaySurface(look)
                                                },
                                                borderColor = cs.outlineVariant,
                                                modifier = Modifier.testTag("contact_sheet_swap_tile_$slotIndex"),
                                            ) {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.MoveObject,
                                                    contentDescription = stringResource(R.string.contact_sheet_swap_angle),
                                                    tint = if (isSwapSource) cs.onTertiaryContainer else cs.onSurface,
                                                    modifier = Modifier
                                                        .padding(densityTokens.microSpacing)
                                                        .size(14.dp),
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
        }
    }
}

@Composable
internal fun ContactSheetGridSelectorRow(
    selectedPreset: TurnaroundPreset,
    enabled: Boolean,
    onSelectPreset: (TurnaroundPreset) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
    ) {
        for (preset in TurnaroundPreset.entries) {
            val isSelected = preset == selectedPreset
            val labelRes = when (preset) {
                TurnaroundPreset.LOOKBOOK_4 -> R.string.contact_sheet_grid_2x2
                TurnaroundPreset.VENDOR_6 -> R.string.contact_sheet_grid_3x2
                TurnaroundPreset.ORBIT_360_8 -> R.string.contact_sheet_grid_4x2
            }
            ThemedSurface(
                onClick = { if (enabled) onSelectPreset(preset) },
                enabled = enabled,
                role = ThemedSurfaceRole.TILE,
                shape = CircleShape,
                containerColor = if (isSelected) {
                    cs.subtleContainerTint(ContainerTone.PRIMARY)
                } else {
                    cs.surfaceContainerHigh
                },
                borderColor = if (isSelected) cs.primaryContainer else cs.outlineVariant,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { selected = isSelected }
                    .testTag("contact_sheet_grid_${preset.name.lowercase()}"),
            ) {
                Box(
                    modifier = Modifier.padding(
                        horizontal = densityTokens.compactSpacing,
                        vertical = densityTokens.rowVerticalPadding,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = if (isSelected) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
