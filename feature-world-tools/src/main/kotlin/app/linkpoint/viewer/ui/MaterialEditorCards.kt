package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.ViewportBoundedPreviewContainer
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun MaterialStudioPreviewCard(
    draft: MaterialEditorDraft,
    isDirty: Boolean,
    isEditable: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val baseColor = Color(draft.baseColorR, draft.baseColorG, draft.baseColorB, 1f)
    val emissiveColor = Color(draft.emissiveR, draft.emissiveG, draft.emissiveB, 1f)
    val alpha = if (draft.alphaMode == AlphaMode.OPAQUE) 1f else draft.baseColorA.coerceIn(0.08f, 1f)
    val metallic = draft.metallicFactor.coerceIn(0f, 1f)
    val roughness = draft.roughnessFactor.coerceIn(0.05f, 1f)

    ViewportBoundedPreviewContainer(
        aspectRatio = 16f / 10f,
        compactHeightFraction = 0.50f,
        minHeight = 140.dp,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainerLowest,
            modifier = Modifier
                .fillMaxSize()
                .testTag("material_editor_preview_card"),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Studio backdrop gradient
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(cs.surfaceContainerLowest, cs.surfaceContainerLow, cs.surfaceContainer),
                        ),
                    )
                    // Subtle floor reflection
                    val center = Offset(size.width * 0.5f, size.height * 0.48f)
                    val radius = minOf(size.width, size.height) * 0.30f
                    drawOval(
                        brush = Brush.radialGradient(
                            colors = listOf(cs.scrim.copy(alpha = 0.55f), Color.Transparent),
                            center = Offset(center.x, center.y + radius * 1.18f),
                            radius = radius * 0.9f,
                        ),
                        topLeft = Offset(center.x - radius * 0.85f, center.y + radius * 1.02f),
                        size = androidx.compose.ui.geometry.Size(radius * 1.7f, radius * 0.32f),
                    )
                    // Main PBR-shaded sphere
                    val lightCenter = Offset(center.x - radius * 0.32f, center.y - radius * 0.34f)
                    val darkShade = Color(
                        red = (baseColor.red * (0.18f + 0.15f * (1f - metallic))).coerceIn(0f, 1f),
                        green = (baseColor.green * (0.18f + 0.15f * (1f - metallic))).coerceIn(0f, 1f),
                        blue = (baseColor.blue * (0.18f + 0.15f * (1f - metallic))).coerceIn(0f, 1f),
                        alpha = alpha,
                    )
                    val midShade = baseColor.copy(alpha = alpha)
                    val highlightTint = Color(
                        red = (baseColor.red * metallic + (1f - metallic)).coerceIn(0f, 1f),
                        green = (baseColor.green * metallic + (1f - metallic)).coerceIn(0f, 1f),
                        blue = (baseColor.blue * metallic + (1f - metallic)).coerceIn(0f, 1f),
                        alpha = (0.35f + (1f - roughness) * 0.65f) * alpha,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to highlightTint,
                                (0.32f + roughness * 0.28f) to midShade,
                                1.0f to darkShade,
                            ),
                            center = lightCenter,
                            radius = radius * 1.45f,
                        ),
                        radius = radius,
                        center = center,
                    )
                    // Emissive glow overlay
                    if (draft.emissiveR > 0.01f || draft.emissiveG > 0.01f || draft.emissiveB > 0.01f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(emissiveColor.copy(alpha = 0.55f), Color.Transparent),
                                center = center,
                                radius = radius * 1.25f,
                            ),
                            radius = radius * 1.25f,
                            center = center,
                        )
                    }
                    // Crisp specular hotspot for low roughness
                    val specRadius = radius * (0.18f + roughness * 0.38f)
                    val specAlpha = ((1f - roughness) * (0.45f + 0.45f * metallic) * alpha).coerceIn(0f, 0.9f)
                    if (specAlpha > 0.02f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(look.specularHighlight.copy(alpha = specAlpha), Color.Transparent),
                                center = lightCenter,
                                radius = specRadius,
                            ),
                            radius = specRadius,
                            center = lightCenter,
                        )
                    }
                }

                // Top-left "glTF 2.0 Preview" pill
                ThemedViewportOverlay(
                    shape = look.badgeShape,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    allowTacticalFrame = false,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(density.cardPadding)
                        .testTag("material_editor_preview_badge"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.material_editor_badge_preview),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                    )
                }

                // Top-right status pill ("Modified" or "Read-only")
                if (!isEditable) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = cs.hudOverlaySurface(look, baseColor = cs.secondaryContainer),
                        borderColor = cs.outline,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(density.cardPadding)
                            .testTag("material_editor_readonly_badge"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.material_editor_badge_read_only),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                        )
                    }
                } else if (isDirty) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = cs.hudOverlaySurface(look, baseColor = cs.primaryContainer),
                        contentColor = cs.onPrimaryContainer,
                        borderColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(density.cardPadding)
                            .testTag("material_editor_modified_badge"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.material_editor_badge_modified),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MaterialSurfacePropertiesCard(
    draft: MaterialEditorDraft,
    enabled: Boolean,
    onDraftChange: (MaterialEditorDraft) -> Unit,
    onPickBaseColor: () -> Unit,
    onPickEmissiveColor: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("material_editor_surface_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.screenPadding,
                    ),
                    vertical = density.screenPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.material_editor_surface_properties),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.material_editor_metallic),
                value = draft.metallicFactor,
                onValueChange = { onDraftChange(draft.copy(metallicFactor = it.coerceIn(0f, 1f))) },
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                modifier = Modifier.testTag("material_editor_metallic_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.material_editor_roughness),
                value = draft.roughnessFactor,
                onValueChange = { onDraftChange(draft.copy(roughnessFactor = it.coerceIn(0f, 1f))) },
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                modifier = Modifier.testTag("material_editor_roughness_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.material_editor_transparency),
                value = draft.transparencyPercent,
                onValueChange = { onDraftChange(draft.withTransparencyPercent(it)) },
                valueRange = 0f..100f,
                enabled = enabled,
                valueFormatter = { "${it.roundToInt()}%" },
                modifier = Modifier.testTag("material_editor_transparency_slider"),
            )
            AdaptiveTwoColumnGrid(
                items = ColorTarget.entries,
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            ) { target, itemModifier ->
                when (target) {
                    ColorTarget.BASE_COLOR -> MaterialColorSwatchButton(
                        label = stringResource(FeatureWorldToolsR.string.material_editor_base_color),
                        hex = draft.baseColorHex(),
                        color = Color(draft.baseColorR, draft.baseColorG, draft.baseColorB, 1f),
                        enabled = enabled,
                        onClick = onPickBaseColor,
                        modifier = itemModifier.testTag("material_editor_base_color_swatch"),
                    )

                    ColorTarget.EMISSIVE -> MaterialColorSwatchButton(
                        label = stringResource(FeatureWorldToolsR.string.material_editor_emissive),
                        hex = draft.emissiveHex(),
                        color = Color(draft.emissiveR, draft.emissiveG, draft.emissiveB, 1f),
                        enabled = enabled,
                        onClick = onPickEmissiveColor,
                        modifier = itemModifier.testTag("material_editor_emissive_swatch"),
                    )
                }
            }
        }
    }
}

@Composable
fun MaterialColorSwatchButton(
    label: String,
    hex: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.TILE,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        enabled = enabled,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.tileShape)
            .semantics { role = Role.Button },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.swatchShape,
                containerColor = color,
                applySurfaceTreatment = false,
                modifier = Modifier.size(24.dp),
            ) {}
            Column(modifier = Modifier.weight(1f)) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) contentCs.onSurface else contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = hex,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun MaterialAlphaRenderingCard(
    draft: MaterialEditorDraft,
    enabled: Boolean,
    onDraftChange: (MaterialEditorDraft) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("material_editor_alpha_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.screenPadding,
                    ),
                    vertical = density.screenPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.material_editor_alpha_rendering),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.itemSpacing,
                verticalSpacing = density.itemSpacing,
            ) {
                val modes = listOf(
                    Triple(AlphaMode.OPAQUE, ViewerResourceBridge.stringResByName("material_editor_alpha_opaque", "Opaque"), "material_editor_alpha_opaque"),
                    Triple(AlphaMode.MASK, ViewerResourceBridge.stringResByName("material_editor_alpha_mask", "Mask"), "material_editor_alpha_mask"),
                    Triple(AlphaMode.BLEND, ViewerResourceBridge.stringResByName("material_editor_alpha_blend", "Blend"), "material_editor_alpha_blend"),
                )
                modes.forEach { (alphaMode, labelRes, tag) ->
                    ThemedChip(
                        selected = draft.alphaMode == alphaMode,
                        enabled = enabled,
                        onClick = { onDraftChange(draft.copy(alphaMode = alphaMode)) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(tag),
                    )
                }
            }
            if (draft.alphaMode == AlphaMode.MASK) {
                ThemedLabeledSlider(
                    label = stringResource(FeatureWorldToolsR.string.material_editor_alpha_cutoff),
                    value = draft.alphaCutoff,
                    onValueChange = { onDraftChange(draft.copy(alphaCutoff = it.coerceIn(0f, 1f))) },
                    valueRange = 0f..1f,
                    enabled = enabled,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("material_editor_alpha_cutoff_slider"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.material_editor_double_sided),
                checked = draft.doubleSided,
                onCheckedChange = { onDraftChange(draft.copy(doubleSided = it)) },
                enabled = enabled,
                modifier = Modifier.testTag("material_editor_double_sided_switch"),
            )
        }
    }
}

@Composable
fun MaterialTexturesCard(
    draft: MaterialEditorDraft,
    textureNames: Map<UUID, String>,
    enabled: Boolean,
    onBrowse: (MaterialEditorTextureSlot) -> Unit,
    onClear: (MaterialEditorTextureSlot) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val noneLabel = stringResource(FeatureWorldToolsR.string.material_editor_texture_none)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("material_editor_textures_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.screenPadding,
                    ),
                    vertical = density.screenPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.material_editor_pbr_textures),
                style = MaterialTheme.typography.titleSmall,
                color = contentCs.onSurface,
            )
            MaterialEditorTextureSlot.entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                val assetId = draft.textures[entry.slot]
                val displayName = when {
                    assetId == null -> noneLabel
                    else -> textureNames[assetId]?.takeIf { it.isNotBlank() } ?: assetId.toString().take(8)
                }
                AdaptiveCompactEntityHeader(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 56.dp)
                        .padding(vertical = density.microSpacing),
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.itemSpacing,
                    trailingSpacing = density.itemSpacing,
                    leading = {
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            shape = look.tileShape,
                            containerColor = if (assetId != null) contentCs.primaryContainer else contentCs.surfaceContainerLowest,
                            enabled = enabled,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.Texture,
                                    contentDescription = null,
                                    tint = if (assetId != null) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    title = {
                        Text(
                            text = stringResource(entry.labelRes()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("material_editor_texture_name_${entry.tagKey}"),
                        )
                    },
                    trailing = {
                        if (assetId != null && enabled) {
                            ThemedIconButton(
                                onClick = { onClear(entry) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("material_editor_clear_${entry.tagKey}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Trash,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.material_editor_clear_texture_cd),
                                )
                            }
                        }
                        ThemedButton(
                            onClick = { onBrowse(entry) },
                            enabled = enabled,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("material_editor_browse_${entry.tagKey}"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.material_editor_browse))
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun MaterialUvTransformsCard(
    draft: MaterialEditorDraft,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    selectedSlot: MaterialEditorTextureSlot,
    onSelectSlot: (MaterialEditorTextureSlot) -> Unit,
    enabled: Boolean,
    onDraftChange: (MaterialEditorDraft) -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
    activeLocale: Locale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale(),
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val currentTransform = draft.transformFor(selectedSlot.slot)
    var repeatUText by remember(selectedSlot, currentTransform.scaleU, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.scaleU, locale = activeLocale))
    }
    var repeatVText by remember(selectedSlot, currentTransform.scaleV, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.scaleV, locale = activeLocale))
    }
    var offsetUText by remember(selectedSlot, currentTransform.offsetU, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.offsetU, locale = activeLocale))
    }
    var offsetVText by remember(selectedSlot, currentTransform.offsetV, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.offsetV, locale = activeLocale))
    }
    var rotationText by remember(selectedSlot, currentTransform.rotation) {
        mutableStateOf(radiansToDegrees(currentTransform.rotation).roundToInt().toString())
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("material_editor_uv_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onToggleExpanded)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = density.screenPadding,
                        ),
                        vertical = density.listSpacing,
                    )
                    .testTag("material_editor_uv_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.material_editor_uv_transforms),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                )
            }
            if (expanded) {
                ThemedHorizontalDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = density.screenPadding,
                            ),
                            vertical = density.screenPadding,
                        ),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    // Per-slot selector chips
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = density.itemSpacing,
                        verticalSpacing = density.itemSpacing,
                    ) {
                        MaterialEditorTextureSlot.entries.forEach { slot ->
                            ThemedChip(
                                selected = selectedSlot == slot,
                                onClick = { onSelectSlot(slot) },
                                label = { Text(stringResource(slot.shortLabelRes())) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("material_editor_uv_slot_${slot.tagKey}"),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedTextField(
                            value = repeatUText,
                            onValueChange = { raw ->
                                repeatUText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(scaleU = v)))
                                }
                            },
                            label = { Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_uv_repeat_u", "Repeat U"))) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_repeat_u"),
                        )
                        ThemedTextField(
                            value = repeatVText,
                            onValueChange = { raw ->
                                repeatVText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(scaleV = v)))
                                }
                            },
                            label = { Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_uv_repeat_v", "Repeat V"))) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_repeat_v"),
                        )
                    }

                    val isFlippedH = (LocaleFormatters.parseDecimalFloat(repeatUText, activeLocale) ?: currentTransform.scaleU) < 0f
                    val isFlippedV = (LocaleFormatters.parseDecimalFloat(repeatVText, activeLocale) ?: currentTransform.scaleV) < 0f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedChip(
                            selected = isFlippedH,
                            enabled = enabled,
                            onClick = {
                                val current = LocaleFormatters.parseDecimalFloat(repeatUText, activeLocale)
                                    ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                                val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                                repeatUText = formatUvNumber(flipped, locale = activeLocale)
                                onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(scaleU = flipped)))
                            },
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_flip_h_cd", "Flip texture horizontally")),
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.SwapVertical,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .rotate(90f),
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_flip_h", "Flip H")),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("material_editor_uv_flip_h"),
                        )
                        ThemedChip(
                            selected = isFlippedV,
                            enabled = enabled,
                            onClick = {
                                val current = LocaleFormatters.parseDecimalFloat(repeatVText, activeLocale)
                                    ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                                val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                                repeatVText = formatUvNumber(flipped, locale = activeLocale)
                                onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(scaleV = flipped)))
                            },
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_flip_v_cd", "Flip texture vertically")),
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.SwapVertical,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_flip_v", "Flip V")),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("material_editor_uv_flip_v"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedTextField(
                            value = offsetUText,
                            onValueChange = { raw ->
                                offsetUText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(offsetU = v)))
                                }
                            },
                            label = { Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_uv_offset_u", "Offset U"))) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_offset_u"),
                        )
                        ThemedTextField(
                            value = offsetVText,
                            onValueChange = { raw ->
                                offsetVText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(offsetV = v)))
                                }
                            },
                            label = { Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_uv_offset_v", "Offset V"))) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_offset_v"),
                        )
                    }

                    ThemedTextField(
                        value = rotationText,
                        onValueChange = { raw ->
                            rotationText = raw
                            LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { deg ->
                                onDraftChange(
                                    draft.withTransform(
                                        selectedSlot.slot,
                                        currentTransform.copy(rotation = degreesToRadians(deg)),
                                    ),
                                )
                            }
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_uv_rotation", "Rotation"))) },
                        trailingIcon = {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.material_editor_uv_deg_suffix),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.padding(end = density.itemSpacing),
                            )
                        },
                        enabled = enabled,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(textInputModifier)
                            .testTag("material_editor_uv_rotation"),
                    )
                }
            }
        }
    }
}

@Composable
fun MaterialColorPickerDialog(
    label: String,
    initialR: Float,
    initialG: Float,
    initialB: Float,
    onConfirm: (Float, Float, Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val initialHsv = remember(initialR, initialG, initialB) { rgbToHsvTriple(initialR, initialG, initialB) }
    var hue by remember { mutableFloatStateOf(initialHsv.first) }
    var sat by remember { mutableFloatStateOf(initialHsv.second) }
    var value by remember { mutableFloatStateOf(initialHsv.third) }
    var hexText by remember { mutableStateOf(rgbToHex(initialR, initialG, initialB)) }
    var hexInvalid by remember { mutableStateOf(false) }

    val (curR, curG, curB) = hsvToRgbTriple(hue, sat, value)

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.material_editor_color_picker_title, label),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("material_editor_color_picker_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(curR, curG, curB) },
                enabled = !hexInvalid,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("material_editor_color_picker_confirm"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("theme_studio_color_picker_done", "Done")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val previewColor = Color(curR, curG, curB, 1f)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.swatchShape,
                    containerColor = previewColor,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("material_editor_color_picker_preview"),
                ) {}
                ThemedTextField(
                    value = hexText,
                    onValueChange = { raw ->
                        hexText = raw
                        val parsed = parseHexRgb(raw)
                        if (parsed != null) {
                            val hsv = rgbToHsvTriple(parsed.first, parsed.second, parsed.third)
                            hue = hsv.first
                            sat = hsv.second
                            value = hsv.third
                            hexInvalid = false
                        } else {
                            hexInvalid = true
                        }
                    },
                    label = { Text(stringResource(FeatureWorldToolsR.string.material_editor_color_hex_label)) },
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.material_editor_color_hex_hint)) },
                    isError = hexInvalid,
                    errorMessage = if (hexInvalid) stringResource(FeatureWorldToolsR.string.material_editor_color_hex_invalid) else null,
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .then(textInputModifier)
                        .testTag("material_editor_color_hex_input"),
                )
            }
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.material_editor_color_hue),
                value = hue,
                onValueChange = {
                    hue = it
                    val (r, g, b) = hsvToRgbTriple(hue, sat, value)
                    hexText = rgbToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..360f,
                valueFormatter = { "${it.roundToInt()}°" },
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.material_editor_color_saturation),
                value = sat,
                onValueChange = {
                    sat = it
                    val (r, g, b) = hsvToRgbTriple(hue, sat, value)
                    hexText = rgbToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..1f,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.material_editor_color_value),
                value = value,
                onValueChange = {
                    value = it
                    val (r, g, b) = hsvToRgbTriple(hue, sat, value)
                    hexText = rgbToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..1f,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
            )
        }
    }
}
