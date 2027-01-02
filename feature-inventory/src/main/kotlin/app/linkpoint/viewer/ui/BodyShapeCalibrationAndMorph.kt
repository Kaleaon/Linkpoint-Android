package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.AvatarHeightMetrics
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Resolve the localized label string resource for a [BodyShapePresetId]. */
@StringRes
fun bodyShapePresetLabelRes(presetId: BodyShapePresetId): Int = when (presetId) {
    BodyShapePresetId.REALISTIC -> UiComponentsR.string.settings_outfits_appearance_preset_realistic
    BodyShapePresetId.PETITE -> UiComponentsR.string.settings_outfits_appearance_preset_petite
    BodyShapePresetId.ATHLETIC -> UiComponentsR.string.settings_outfits_appearance_preset_athletic
    BodyShapePresetId.TALL -> UiComponentsR.string.settings_outfits_appearance_preset_tall
    BodyShapePresetId.STYLIZED -> UiComponentsR.string.settings_outfits_appearance_preset_stylized
}

/**
 * Live Height & Proportion Calibration strip displayed at the top of `BodyShapeStudioContent`
 * in both `OutfitsAppearanceScreen` and the dockable `BodyShapeStudioSheet` half-sheet.
 */
@Composable
fun BodyShapeHeightCalibrationCard(
    metrics: AvatarHeightMetrics,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val metricText = metrics.formatMetric()
    val imperialText = metrics.formatImperial()
    val headsText = stringResource(
        UiComponentsR.string.settings_outfits_appearance_proportion_heads,
        metrics.headToBodyRatio,
    )
    val calibrationStateDesc = "$metricText, $imperialText, $headsText"

    ThemedAccordionBodyContainer(
        containerColor = look.cardSurface,
        boxedContentPadding = PaddingValues(
            horizontal = density.menuItemHorizontalPadding,
            vertical = density.listSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { stateDescription = calibrationStateDesc }
            .testTag("shape_height_calibration_card"),
    ) { contentPadding ->
        val cs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.settings_outfits_appearance_height_calibration),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = metricText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("shape_calibration_metric"),
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = imperialText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("shape_calibration_imperial"),
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.settings_outfits_appearance_proportion_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = headsText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("shape_calibration_proportion"),
                )
            }
        }
    }
}

/** Horizontal scrollable row of sex-aware proportional body shape preset chips. */
@Composable
fun BodyShapePresetChipsRow(
    selectedPresetId: BodyShapePresetId?,
    enabled: Boolean,
    onSelectPreset: (BodyShapePresetId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    LinkpointHorizontalScrollStrip(
        modifier = modifier
            .fillMaxWidth()
            .testTag("shape_preset_row"),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (preset in BodyShapeEditorLogic.proportionalPresets) {
            val label = stringResource(bodyShapePresetLabelRes(preset.id))
            ThemedChip(
                label = label,
                active = selectedPresetId == preset.id,
                enabled = enabled,
                onClick = { onSelectPreset(preset.id) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_preset_${preset.id.testTagSuffix}"),
            )
        }
    }
}

/**
 * Two-shape Morph Blender card supporting saved `WearableType.SHAPE` inventory targets,
 * live 0-100% interpolation preview, per-region lock chips (`Face`, `Torso`, `Legs`),
 * opposite-sex mismatch warning, and single-undoable-step commit (`Apply Blend`).
 */
@Composable
fun BodyShapeMorphBlenderCard(
    editorState: BodyShapeEditorState,
    baseShapeName: String,
    savedShapeItems: List<InventoryItem>,
    isSyncInProgress: Boolean,
    onSelectTarget: (InventoryItem) -> Unit,
    onRetryTarget: () -> Unit,
    onBlendFactorChanged: (Float) -> Unit,
    onToggleLockGroup: (ShapeMorphLockGroup) -> Unit,
    onConfirmSexMismatch: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val morph = editorState.morphBlend
    val isMale = editorState.isMale
    val sexMismatch = morph.isSexMismatch(isMale)
    val canScrub = morph.canScrubOrApply(isMale) && !isSyncInProgress
    var pickerExpanded by remember(morph.targetItemId) { mutableStateOf(morph.targetItemId == null) }

    val baseMetrics = remember(editorState.params) { VisualParams.computeHeightMetrics(editorState.params) }
    val previewMetrics = remember(editorState.previewParams) { VisualParams.computeHeightMetrics(editorState.previewParams) }
    val deltaText = VisualParams.formatHeightDeltaCm(baseMetrics.heightMeters, previewMetrics.heightMeters)
    val percentInt = (morph.blendFactor * 100f).roundToInt().coerceIn(0, 100)
    val lockedStateLabel = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_locked_state)
    val unlockedStateLabel = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_unlocked_state)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        contentPadding = PaddingValues(
            horizontal = density.menuItemHorizontalPadding,
            vertical = density.listSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("shape_morph_blender_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            // Shape A / Shape B header pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.compactSpacing),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_morph_shape_a"),
                ) {
                    val tileCs = MaterialTheme.colorScheme
                    Text(
                        text = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_shape_a, baseShapeName),
                        style = MaterialTheme.typography.labelMedium,
                        color = tileCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val shapeBDisplayName = morph.targetName
                    ?: stringResource(UiComponentsR.string.settings_outfits_appearance_morph_select_shape)
                ThemedSurface(
                    onClick = { pickerExpanded = !pickerExpanded },
                    enabled = !isSyncInProgress,
                    role = ThemedSurfaceRole.TILE,
                    borderColor = cs.primary,
                    contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.compactSpacing),
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_morph_target_picker"),
                ) {
                    val tileCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_shape_b, shapeBDisplayName),
                            style = MaterialTheme.typography.labelMedium,
                            color = tileCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.size(look.densityTokens.microSpacing))
                        Icon(
                            imageVector = LinkpointIcons.Nav.ExpandMore,
                            contentDescription = null,
                            tint = tileCs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Inline saved inventory shape picker
            if (pickerExpanded) {
                if (savedShapeItems.isEmpty()) {
                    ThemedInlineStatusBanner(
                        message = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_no_saved_shapes),
                        tone = StatusBadgeTone.NEUTRAL,
                        icon = LinkpointIcons.Status.NoResults,
                        modifier = Modifier.testTag("shape_morph_empty_inventory"),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shape_morph_inventory_list"),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    ) {
                        for (item in savedShapeItems.take(12)) {
                            val selected = item.id == morph.targetItemId
                            ThemedSurface(
                                onClick = {
                                    pickerExpanded = false
                                    onSelectTarget(item)
                                },
                                enabled = !isSyncInProgress,
                                selected = selected,
                                role = ThemedSurfaceRole.TILE,
                                borderColor = if (selected) cs.primary else null,
                                contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.compactSpacing),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("shape_morph_pick_${item.id}"),
                            ) {
                                val pickCs = MaterialTheme.colorScheme
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selected) pickCs.primary else pickCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Loading / error / sex-mismatch inline status
            val morphErrorMessage = morph.errorMessage
            when {
                morph.loading -> {
                    val targetLabel = morph.targetName.orEmpty()
                    ThemedInlineStatusBanner(
                        message = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_loading, targetLabel),
                        tone = StatusBadgeTone.PRIMARY,
                        icon = null,
                        leadingContent = {
                            CrystalLoader(
                                modifier = Modifier.size(16.dp),
                                variant = CrystalLoaderVariant.Inline,
                                bounded = true,
                            )
                        },
                        modifier = Modifier.testTag("shape_morph_loading_banner"),
                    )
                }

                morphErrorMessage != null -> {
                    ThemedInlineStatusBanner(
                        message = morphErrorMessage,
                        tone = StatusBadgeTone.ERROR,
                        icon = LinkpointIcons.Status.ErrorOutline,
                        modifier = Modifier.testTag("shape_morph_error_banner"),
                        trailingAction = {
                            ThemedButton(
                                onClick = onRetryTarget,
                                enabled = !isSyncInProgress && morph.targetAssetId != null,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("shape_morph_retry"),
                            ) {
                                Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_retry", "Retry")))
                            }
                        },
                    )
                }

                sexMismatch && !morph.sexMismatchConfirmed -> {
                    val targetLabel = morph.targetName.orEmpty()
                    ThemedInlineStatusBanner(
                        message = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_sex_mismatch, targetLabel),
                        tone = StatusBadgeTone.WARNING,
                        icon = LinkpointIcons.Status.Warning,
                        modifier = Modifier.testTag("shape_morph_sex_mismatch_banner"),
                        trailingAction = {
                            ThemedButton(
                                onClick = onConfirmSexMismatch,
                                enabled = !isSyncInProgress,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("shape_morph_confirm_sex_mismatch"),
                            ) {
                                Text(stringResource(UiComponentsR.string.settings_outfits_appearance_morph_confirm_sex_mismatch))
                            }
                        },
                    )
                }
            }

            // 0-100% Morph Blend slider
            val morphBlendLabel = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_blend_label)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val useRow = !isCompactActionBarSpace(
                        maxWidth = maxWidth,
                        fontScale = currentEffectiveFontScale(),
                    )
                    MovableReflowRowOrColumn(
                        useRow = useRow,
                        horizontalSpacing = look.densityTokens.compactSpacing,
                        verticalSpacing = look.densityTokens.microSpacing,
                        primaryRowModifier = { Modifier.weight(1f) },
                        secondaryRowModifier = { Modifier },
                        primaryColumnModifier = { Modifier.fillMaxWidth() },
                        secondaryColumnModifier = { Modifier.fillMaxWidth() },
                        primaryContent = { slotModifier ->
                            Text(
                                text = morphBlendLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                                maxLines = if (useRow) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = slotModifier,
                            )
                        },
                        secondaryContent = { slotModifier ->
                            ThemedFlowActionRow(
                                modifier = slotModifier,
                                fillMaxWidth = !useRow,
                                horizontalSpacing = look.densityTokens.compactSpacing,
                                verticalSpacing = look.densityTokens.microSpacing,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (morph.isReady) {
                                    Text(
                                        text = deltaText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("shape_morph_delta"),
                                    )
                                }
                                Text(
                                    text = "$percentInt%",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("shape_morph_percent"),
                                )
                            }
                        },
                    )
                }
                ThemedSlider(
                    value = morph.blendFactor,
                    onValueChange = onBlendFactorChanged,
                    enabled = canScrub,
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = morphBlendLabel
                            stateDescription = "$percentInt%"
                        }
                        .testTag("shape_morph_slider"),
                )
            }

            // Category lock chips
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("shape_morph_lock_row"),
            ) {
                val lockSpecs = listOf(
                    Triple(
                        ShapeMorphLockGroup.FACE,
                        UiComponentsR.string.settings_outfits_appearance_morph_lock_face,
                        "shape_morph_lock_face",
                    ),
                    Triple(
                        ShapeMorphLockGroup.TORSO,
                        UiComponentsR.string.settings_outfits_appearance_morph_lock_torso,
                        "shape_morph_lock_torso",
                    ),
                    Triple(
                        ShapeMorphLockGroup.LEGS,
                        UiComponentsR.string.settings_outfits_appearance_morph_lock_legs,
                        "shape_morph_lock_legs",
                    ),
                )
                for ((group, labelRes, tag) in lockSpecs) {
                    val locked = morph.isGroupLocked(group)
                    ThemedChip(
                        label = stringResource(labelRes),
                        icon = if (locked) LinkpointIcons.System.Locked else LinkpointIcons.System.Unlocked,
                        active = locked,
                        enabled = !isSyncInProgress,
                        onClick = { onToggleLockGroup(group) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { stateDescription = if (locked) lockedStateLabel else unlockedStateLabel }
                            .testTag(tag),
                    )
                }
            }

            // Cancel & Apply Blend footer
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_cancel),
                        onClick = onCancel,
                        enabled = !isSyncInProgress,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = PaddingValues(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = density.screenPadding,
                            ),
                            vertical = density.compactSpacing,
                        ),
                        testTag = "shape_morph_cancel",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(UiComponentsR.string.settings_outfits_appearance_morph_apply),
                        onClick = onApply,
                        enabled = canScrub && morph.blendFactor > 0f,
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = density.screenPadding,
                            ),
                            vertical = density.compactSpacing,
                        ),
                        testTag = "shape_morph_apply",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = look.densityTokens.compactSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
            )
        }
    }
}
