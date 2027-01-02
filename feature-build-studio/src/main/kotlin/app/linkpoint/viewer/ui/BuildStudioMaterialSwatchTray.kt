package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Shared horizontal Material Swatch Tray rendered in [BuildStudioTextureTab] above the Legacy
 * and PBR sections, matching the approved Stitch layout:
 * - Header: "Material Swatches" + `Pick Face` button + `Save` button
 * - Horizontal scrollable strip of square preview tiles with PBR/Legacy badge and pin indicator
 * - Compact manage row for the active swatch (Pin/Unpin, Delete, Clear)
 * - Selective apply filter chips (`PBR Material`, `Diffuse`, `Blinn-Phong`, `UV / Scale`)
 */
@Composable
fun BuildStudioMaterialSwatchTray(
    swatches: List<MaterialSwatch>,
    selectedSwatchId: UUID?,
    channels: MaterialSwatchApplyChannels,
    canPickFace: Boolean,
    applyEnabled: Boolean,
    onPickFace: () -> Unit,
    onSaveCurrentFace: () -> Unit,
    onApplySwatch: (MaterialSwatch) -> Unit,
    onTogglePin: (UUID) -> Unit,
    onRemoveSwatch: (UUID) -> Unit,
    onClearUnpinned: () -> Unit,
    onChannelsChange: (MaterialSwatchApplyChannels) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val activeSwatch = swatches.firstOrNull { it.id == selectedSwatchId } ?: swatches.firstOrNull()

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag("build_material_swatch_tray"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            // Card Header: Title + Pick Face + Save
            AdaptiveCompactEntityHeader(
                horizontalSpacing = densityTokens.itemSpacing,
                verticalSpacing = densityTokens.itemSpacing,
                title = {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_swatch_tray_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailing = {
                    ThemedFlowActionRow(
                        horizontalSpacing = densityTokens.itemSpacing,
                        verticalSpacing = densityTokens.itemSpacing,
                        itemVerticalAlignment = Alignment.CenterVertically,
                        fillMaxWidth = false,
                    ) {
                        if (canPickFace) {
                            ThemedButton(
                                onClick = onPickFace,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("build_swatch_pick_face"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.System.GlassTint,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(BuildStudioR.string.world_build_studio_swatch_pick_face),
                                    modifier = Modifier.padding(start = densityTokens.compactSpacing),
                                )
                            }
                        }
                        ThemedButton(
                            onClick = onSaveCurrentFace,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("build_swatch_save_current"),
                        ) {
                            Text(text = stringResource(BuildStudioR.string.world_build_studio_swatch_save))
                        }
                    }
                },
            )

            // Horizontal Swatch Strip (or empty state hint)
            if (swatches.isEmpty()) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_swatch_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("build_swatch_empty_hint"),
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("build_swatch_strip"),
                ) {
                    itemsIndexed(swatches, key = { _, item -> item.id }) { index, swatch ->
                        val isSelected = swatch.id == activeSwatch?.id
                        MaterialSwatchTile(
                            swatch = swatch,
                            isSelected = isSelected,
                            enabled = applyEnabled,
                            onClick = { onApplySwatch(swatch) },
                            modifier = Modifier.testTag("build_swatch_tile_$index"),
                        )
                    }
                }

                // Active swatch management row (Pin, Delete, Clear unpinned) with 48dp touch targets
                if (activeSwatch != null) {
                    val hasUnpinned = swatches.any { !it.pinned }
                    AdaptiveCompactEntityHeader(
                        trailingSpacing = densityTokens.microSpacing,
                        title = {
                            Text(
                                text = viewerPluralStringResource(
                                    "world_build_studio_swatch_count_format",
                                    "%1\$d / %2\$d swatch",
                                    "%1\$d / %2\$d swatches",
                                    swatches.size,
                                    swatches.size,
                                    BuildStudioMaterialSwatchLogic.MAX_SWATCHES,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.testTag("build_swatch_count"),
                            )
                        },
                        trailing = {
                            ThemedFlowActionRow(
                                horizontalSpacing = densityTokens.microSpacing,
                                verticalSpacing = densityTokens.compactSpacing,
                                itemVerticalAlignment = Alignment.CenterVertically,
                                fillMaxWidth = false,
                            ) {
                                ThemedIconButton(
                                    onClick = { onTogglePin(activeSwatch.id) },
                                    checked = activeSwatch.pinned,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("build_swatch_pin"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Pin,
                                        contentDescription = stringResource(
                                            if (activeSwatch.pinned) {
                                                BuildStudioR.string.world_build_studio_swatch_unpin_cd
                                            } else {
                                                BuildStudioR.string.world_build_studio_swatch_pin_cd
                                            },
                                        ),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onRemoveSwatch(activeSwatch.id) },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("build_swatch_delete"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Trash,
                                        contentDescription = stringResource(BuildStudioR.string.world_build_studio_swatch_delete_cd),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                if (hasUnpinned) {
                                    ThemedButton(
                                        onClick = onClearUnpinned,
                                        variant = ThemedButtonVariant.TEXT,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("build_swatch_clear"),
                                    ) {
                                        Text(text = stringResource(BuildStudioR.string.world_build_studio_swatch_clear))
                                    }
                                }
                            }
                        },
                    )
                }
            }

            // Selective Apply Filter Chips (horizontal scroll, >= 48dp touch target height)
            LinkpointHorizontalScrollStrip(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("build_swatch_channel_strip"),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SwatchChannelFilterChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_swatch_channel_pbr),
                    selected = channels.pbrMaterial,
                    onClick = { onChannelsChange(channels.copy(pbrMaterial = !channels.pbrMaterial)) },
                    testTag = "build_swatch_chip_pbr",
                )
                SwatchChannelFilterChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_swatch_channel_diffuse),
                    selected = channels.diffuse,
                    onClick = { onChannelsChange(channels.copy(diffuse = !channels.diffuse)) },
                    testTag = "build_swatch_chip_diffuse",
                )
                SwatchChannelFilterChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_swatch_channel_blinn_phong),
                    selected = channels.blinnPhong,
                    onClick = { onChannelsChange(channels.copy(blinnPhong = !channels.blinnPhong)) },
                    testTag = "build_swatch_chip_blinn_phong",
                )
                SwatchChannelFilterChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_swatch_channel_uv_scale),
                    selected = channels.uvScale,
                    onClick = { onChannelsChange(channels.copy(uvScale = !channels.uvScale)) },
                    testTag = "build_swatch_chip_uv_scale",
                )
            }
        }
    }
}

@Composable
private fun SwatchChannelFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedChip(
        selected = selected,
        onClick = onClick,
        label = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                if (selected) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    )
}

@Composable
private fun MaterialSwatchTile(
    swatch: MaterialSwatch,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val border = if (isSelected) {
        look.borderStroke(
            color = cs.primaryContainer,
            width = look.emphasisBorderWidth(),
            containerColor = cs.surfaceContainerLow,
        )
    } else {
        look.borderStroke(
            color = cs.outlineVariant,
            containerColor = cs.surfaceContainerLow,
        )
    }
    val modeBadgeText = stringResource(
        if (swatch.hasPbr) {
            BuildStudioR.string.world_build_studio_mode_pbr
        } else {
            BuildStudioR.string.world_build_studio_mode_legacy
        },
    )
    val displayLabel = swatch.label.ifBlank {
        viewerStringResource(
            ViewerHostStringKey.WORLD_BUILD_STUDIO_SWATCH_DEFAULT_FACE_LABEL,
            (swatch.sourceFaceIndex ?: 0).coerceAtLeast(0),
        )
    }
    val tileCd = stringResource(BuildStudioR.string.world_build_studio_swatch_tile_cd, displayLabel, modeBadgeText)

    val fontScale = currentEffectiveFontScale().coerceIn(1f, 2f)
    val tileWidth = (128f * fontScale).dp

    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.TILE,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        border = border,
        enabled = enabled,
        modifier = modifier
            .width(tileWidth)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(look.tileShape)
            .semantics {
                role = Role.Button
                selected = isSelected
                contentDescription = tileCd
            },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(densityTokens.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 80.dp, max = 80.dp)
                    .clip(look.tileShape)
                    .background(contentCs.surfaceContainerLowest),
            ) {
                MaterialPreviewSphere(
                    rgba = swatch.previewRgba(),
                    metallic = swatch.previewMetallic(),
                    roughness = swatch.previewRoughness(),
                    modifier = Modifier.fillMaxSize(),
                )
                if (swatch.pinned) {
                    ThemedViewportOverlay(
                        shape = look.badgeShape,
                        containerColor = contentCs.hudOverlaySurface(look, baseColor = contentCs.surface),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        allowTacticalFrame = false,
                        enabled = enabled,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(densityTokens.microSpacing)
                            .size(20.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Pin,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
                ThemedViewportOverlay(
                    shape = look.badgeShape,
                    containerColor = contentCs.hudOverlaySurface(look, baseColor = contentCs.surface),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    allowTacticalFrame = false,
                    enabled = enabled,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(densityTokens.microSpacing),
                ) {
                    val overlayCs = MaterialTheme.colorScheme
                    Text(
                        text = modeBadgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (swatch.hasPbr) overlayCs.primary else overlayCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = densityTokens.microSpacing, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = displayLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (isSelected) contentCs.onSurface else contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Procedural 3D-style shaded sphere preview rendered in Compose [Canvas] using the swatch's
 * base/diffuse color, metallic factor, and roughness factor.
 */
@Composable
private fun MaterialPreviewSphere(
    rgba: FloatArray,
    metallic: Float,
    roughness: Float,
    modifier: Modifier = Modifier,
) {
    val baseColor = Color(
        red = rgba.getOrElse(0) { 1f },
        green = rgba.getOrElse(1) { 1f },
        blue = rgba.getOrElse(2) { 1f },
        alpha = 1f,
    )
    Canvas(modifier = modifier) {
        val radius = size.minDimension * 0.38f
        val center = Offset(size.width / 2f, size.height / 2f)
        val highlightCenter = Offset(center.x - radius * 0.35f, center.y - radius * 0.35f)

        val specularBoost = (1f - roughness).coerceIn(0.15f, 1f) * (0.45f + metallic * 0.55f)
        val highlightColor = Color(
            red = (baseColor.red + (1f - baseColor.red) * specularBoost).coerceIn(0f, 1f),
            green = (baseColor.green + (1f - baseColor.green) * specularBoost).coerceIn(0f, 1f),
            blue = (baseColor.blue + (1f - baseColor.blue) * specularBoost).coerceIn(0f, 1f),
            alpha = 1f,
        )
        val shadowFactor = (0.28f - metallic * 0.12f).coerceIn(0.12f, 0.35f)
        val shadowColor = Color(
            red = baseColor.red * shadowFactor,
            green = baseColor.green * shadowFactor,
            blue = baseColor.blue * shadowFactor,
            alpha = 1f,
        )

        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to highlightColor,
                    0.55f to baseColor,
                    1.0f to shadowColor,
                ),
                center = highlightCenter,
                radius = radius * 1.45f,
            ),
            radius = radius,
            center = center,
        )
    }
}

/**
 * Compact floating translucent pill shown over the 3D viewport while in-world Face Dropper mode
 * is active, matching the approved Stitch design (`Tap any face to sample material` + Cancel).
 */
@Composable
fun BuildStudioFaceDropperBar(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val containerColor = cs.hudOverlaySurface(look)
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.chipShape,
        containerColor = containerColor,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            surfaceBackground = containerColor,
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("build_face_dropper_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.itemSpacing),
            modifier = Modifier.padding(start = densityTokens.screenPadding, end = densityTokens.microSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.World.TargetCrosshair,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_face_dropper_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ThemedIconButton(
                onClick = onCancel,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("build_face_dropper_cancel"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(BuildStudioR.string.world_build_studio_face_dropper_cancel_cd),
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
