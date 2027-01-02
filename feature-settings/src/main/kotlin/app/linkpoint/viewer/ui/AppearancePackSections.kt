package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.*
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveTileGrid
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun rememberMaterialYouPreviewSwatches(): List<Color> {
    val systemDarkTheme = isSystemInDarkTheme()
    val dynamicScheme = rememberPlatformDynamicColorScheme(darkTheme = systemDarkTheme)
    return remember(dynamicScheme, systemDarkTheme) {
        if (dynamicScheme != null) {
            listOf(
                dynamicScheme.background,
                dynamicScheme.surface,
                dynamicScheme.primary,
                dynamicScheme.secondary,
                dynamicScheme.tertiary,
            )
        } else {
            val fallback = Palettes.dynamicFallbackFor(darkTheme = systemDarkTheme)
            listOf("bg", "surf", "pri", "sec", "sec2").map { Color(fallback.c.getValue(it)) }
        }
    }
}

/**
 * Resolves the container and clip shape for a featured design combo chip.
 *
 * Art Deco stepped chips always use [RectangleShape] so the surface fill and clip align with
 * [Modifier.artDecoSteppedFrame]'s sharp rectangular border and stepped corner brackets even when
 * a rounded active layout (such as Liquid Glass or M3 Expressive) is selected.
 */
fun resolveFeaturedComboChipShape(
    activeLayout: LayoutPack,
    comboLayout: LayoutPack,
): Shape = if (LookResolver.previewCardChromeFor(comboLayout) == PreviewCardChrome.ART_DECO_STEPPED) {
    RectangleShape
} else {
    SettingsThemeStyle.buttonShape(activeLayout)
}

/** One-tap curated design combos (Pip-Boy 3000, Mojave Amber, Stargate Atlantis, Liquid Glass, etc.). */
@Composable
fun FeaturedDesignCombosStrip(
    currentLayoutKey: String,
    currentPaletteKey: String,
    onSelectCombo: (FeaturedDesignCombo) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val materialYouSwatches = rememberMaterialYouPreviewSwatches()

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_appearance_featured_combos_title))
        FocusableHorizontalStrip(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("appearance_featured_combos"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (combo in LayoutPacks.FEATURED_COMBOS) {
                val comboLayout = LayoutPacks.byKey(combo.layoutKey)
                val comboPalette = Palettes.byKey(combo.paletteKey)
                val isSelected = currentLayoutKey == combo.layoutKey && currentPaletteKey == combo.paletteKey
                val isArtDecoStepped = LookResolver.previewCardChromeFor(comboLayout) == PreviewCardChrome.ART_DECO_STEPPED
                val shape = resolveFeaturedComboChipShape(
                    activeLayout = layout,
                    comboLayout = comboLayout,
                )
                val chipColors = resolveFeaturedComboChipColors(cs, isSelected, highContrast = LocalHighContrastEnabled.current)
                val comboSwatches = if (comboPalette.isDynamicPalette()) {
                    listOf(materialYouSwatches[0], materialYouSwatches[2], materialYouSwatches[3])
                } else {
                    listOf("bg", "pri", "sec").map { Color(comboPalette.c.getValue(it)) }
                }
                val comboAccent = comboSwatches[1]
                ThemedSurface(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        onSelectCombo(combo)
                    },
                    role = ThemedSurfaceRole.TILE,
                    selected = isSelected,
                    shape = shape,
                    containerColor = chipColors.containerColor,
                    contentColor = chipColors.contentColor,
                    border = if (isArtDecoStepped) {
                        null
                    } else {
                        val look = LocalLinkpointLook.current
                        look.borderStroke(
                            color = chipColors.borderColor,
                            width = if (isSelected) look.emphasisBorderWidth(1.5.dp) else 1.dp,
                        )
                    },
                    useDefaultBorder = !isArtDecoStepped,
                    modifier = Modifier
                        .stripFocusableItem()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(shape)
                        .then(
                            if (isArtDecoStepped) {
                                Modifier.artDecoSteppedFrame(
                                    metallic = comboPalette.effects?.metallic,
                                    fallbackAccent = if (isSelected) cs.primary else comboAccent,
                                    outerStrokeWidth = if (isSelected) 1.5.dp else 1.dp,
                                    bracketStrokeWidth = 1.5.dp,
                                    stepOuterLength = 7.dp,
                                    stepInnerLength = 3.5.dp,
                                    stepInset = 2.dp,
                                    surfaceBackground = chipColors.containerColor.takeIf { it.alpha > 0f } ?: cs.background,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .semantics { role = Role.Button }
                        .testTag("featured_combo_${combo.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                            for (swatch in comboSwatches) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(swatch)
                                        .themedBorder(
                                            color = cs.outlineVariant,
                                            width = 0.5.dp,
                                            shape = LocalLinkpointLook.current.badgeShape,
                                            allowOnTonal = true,
                                        ),
                                )
                            }
                        }
                        Text(
                            text = SettingsThemeStyle.formatTitle(
                                combo.localizedLabel(),
                                layout,
                                preserveProperNoun = true,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = chipColors.labelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AppearanceLayoutPackSection(
    currentLayoutKey: String,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
    onSelectLayout: (String) -> Unit,
    onToggleCrtEffects: ((Boolean) -> Unit)? = null,
    onToggleGlassEffects: ((Boolean) -> Unit)? = null,
    crtPausedByPowerPolicy: Boolean = false,
    glassPausedByPowerPolicy: Boolean = false,
    crtPausedByReducedMotion: Boolean = false,
) {
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val highContrast = LocalHighContrastEnabled.current
    val reducedMotion = rememberReducedMotionEnabled()
    val activeChrome = LayoutPacks.byKey(currentLayoutKey).navChrome
    val isPipBoy = activeChrome == NavChrome.PIP_BOY
    val supportsGlass = activeChrome.supportsGlassEffects()
    val crtStatus = resolveCrtStatus(
        crtEffectsEnabled = crtEffectsEnabled,
        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
        highContrast = highContrast,
        reducedMotion = reducedMotion,
        crtPausedByReducedMotion = crtPausedByReducedMotion,
    )
    val crtPausedNoteRes = when (crtStatus) {
        CrtStatus.PAUSED_POWER -> FeatureSettingsR.string.settings_appearance_effects_paused_note
        CrtStatus.PAUSED_A11Y -> ViewerResourceBridge.stringResByName("settings_appearance_crt_accessibility_paused_note", "Paused while High Contrast or reduced motion is active")
        CrtStatus.ON, CrtStatus.OFF, CrtStatus.SUPPRESSED_VIEWPORT -> null
    }
    val glassPausedNoteRes = when {
        glassPausedByPowerPolicy -> FeatureSettingsR.string.settings_appearance_effects_paused_note
        glassEffectsEnabled && highContrast -> ViewerResourceBridge.stringResByName("settings_appearance_glass_high_contrast_paused_note", "Paused while High Contrast is active")
        else -> null
    }

    val motion = rememberEffectiveLinkpointMotion()
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_appearance_layout_pack_title, LayoutPacks.ALL.size))
        Text(
            text = stringResource(FeatureSettingsR.string.settings_appearance_picker_structural_geometry_framing_typography_a, Palettes.ALL.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(
            visible = isPipBoy && onToggleCrtEffects != null,
            enter = motion.expandEnterTransition(),
            exit = motion.shrinkExitTransition(),
        ) {
            if (onToggleCrtEffects != null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(FeatureSettingsR.string.settings_appearance_crt_title),
                            summary = stringResource(FeatureSettingsR.string.settings_appearance_crt_summary),
                            checked = crtEffectsEnabled,
                            onCheckedChange = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onToggleCrtEffects(it)
                            },
                            modifier = Modifier
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                                .testTag("appearance_crt_scanlines_switch"),
                        )
                        if (crtPausedNoteRes != null) {
                            Text(
                                text = stringResource(crtPausedNoteRes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.sectionSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                                    .testTag("appearance_crt_paused_note"),
                            )
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = supportsGlass && onToggleGlassEffects != null,
            enter = motion.expandEnterTransition(),
            exit = motion.shrinkExitTransition(),
        ) {
            if (onToggleGlassEffects != null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(FeatureSettingsR.string.settings_appearance_glass_title),
                            summary = stringResource(FeatureSettingsR.string.settings_appearance_glass_summary),
                            checked = glassEffectsEnabled,
                            onCheckedChange = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onToggleGlassEffects(it)
                            },
                            modifier = Modifier
                                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                                .testTag("appearance_glass_effects_switch"),
                        )
                        if (glassPausedNoteRes != null) {
                            Text(
                                text = stringResource(glassPausedNoteRes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.sectionSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                                    .testTag("appearance_glass_paused_note"),
                            )
                        }
                    }
                }
            }
        }
        val activeLayout = LayoutPacks.byKey(currentLayoutKey)
        val gridPad = (activeLayout.spacingUnit * 0.65f).coerceIn(6.dp, 12.dp)
        val pickerContainerColor = resolveLayoutPackPickerContainerColor(
            activeLayout = activeLayout,
            colorScheme = MaterialTheme.colorScheme,
        )
        val pickerContainerBorder = resolveLayoutPackPickerContainerBorder(
            activeLayout = activeLayout,
            look = LocalLinkpointLook.current,
            colorScheme = MaterialTheme.colorScheme,
            containerColor = pickerContainerColor,
        )
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = pickerContainerColor,
            border = pickerContainerBorder,
            useDefaultBorder = false,
            bevelRaised = resolveLayoutPackPickerContainerBevelRaised(activeLayout),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("appearance_layout_packs_recessed_container"),
        ) {
            AdaptiveTileGrid(
                items = LayoutPacks.ALL,
                minColumnWidth = 176.dp,
                maxColumns = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(gridPad)
                    .selectableGroup(),
            ) { pack, itemModifier ->
                val isSelected = currentLayoutKey == pack.key
                LayoutPackTile(
                    pack = pack,
                    selected = isSelected,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        if (isSelected) {
                            performUiAudio(UiInteractionSound.SELECTION_TICK)
                        }
                        onSelectLayout(pack.key)
                    },
                    modifier = itemModifier,
                )
            }
        }
    }
}

@Composable
fun AppearanceColourPackSection(
    currentPaletteKey: String,
    selectedFamily: PaletteFamily,
    onSelectFamily: (PaletteFamily) -> Unit,
    onSelectPalette: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val activePalette = Palettes.byKey(currentPaletteKey)
    val isMaterialYouActive = activePalette.isDynamicPalette()
    val activeGroup = activePalette.family()
    val materialYouSwatches = rememberMaterialYouPreviewSwatches()

    // All colour preset groups start minimized and clearly labelled; users expand any group on demand.
    var expandedGroupKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val groupsToRender = if (selectedFamily == PaletteFamily.ALL) {
        PRESET_GROUP_ORDER
    } else {
        listOf(selectedFamily)
    }
    val allVisibleExpanded = groupsToRender.isNotEmpty() && groupsToRender.all { it.name in expandedGroupKeys }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = stringResource(FeatureSettingsR.string.settings_appearance_colour_presets_title, Palettes.ALL.size),
                modifier = Modifier.weight(1f),
            )
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    expandedGroupKeys = if (allVisibleExpanded) {
                        expandedGroupKeys.filterNot { k -> groupsToRender.any { it.name == k } }
                    } else {
                        (expandedGroupKeys + groupsToRender.map { it.name }).distinct()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("colour_presets_expand_all_toggle"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(
                    text = stringResource(
                        if (allVisibleExpanded) {
                            FeatureSettingsR.string.settings_appearance_minimize_all
                        } else {
                            FeatureSettingsR.string.settings_appearance_expand_all
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        // Compact active colour preset indicator visible even when all preset groups are minimized.
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("colour_presets_active_summary"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    val activeSwatches = if (isMaterialYouActive) {
                        materialYouSwatches
                    } else {
                        listOf("bg", "surf", "pri", "sec", "sec2").map { Color(activePalette.c.getValue(it)) }
                    }
                    for (swatch in activeSwatches) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(LocalLinkpointLook.current.badgeShape)
                                .background(swatch)
                                .themedBorder(
                                    color = contentCs.outlineVariant,
                                    width = 0.75.dp,
                                    shape = LocalLinkpointLook.current.badgeShape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = viewerStringResource(
                            "settings_appearance_picker_active",
                            "Active: %1\$s",
                            SettingsThemeStyle.formatTitle(
                                activePalette.localizedName(),
                                layout,
                                preserveProperNoun = true,
                            ),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isMaterialYouActive) {
                            stringResource(
                                if (isDynamicColorSupported()) {
                                    ViewerResourceBridge.stringResByName("settings_theme_palette_material_you_note", "Dynamic wallpaper colors following system dark mode")
                                } else {
                                    FeatureSettingsR.string.settings_theme_palette_material_you_fallback_note
                                },
                            )
                        } else {
                            stringResource(FeatureSettingsR.string.settings_appearance_picker_tap_any_preset_group_below, stringResource(activeGroup.labelRes))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        MaterialYouPaletteTile(
            selected = currentPaletteKey == Palettes.MATERIAL_YOU_KEY,
            swatches = materialYouSwatches,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                onSelectPalette(Palettes.MATERIAL_YOU_KEY)
            },
        )

        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
        ) {
            for (fam in STATIC_PALETTE_FILTER_FAMILIES) {
                ThemedChip(
                    label = stringResource(fam.labelRes),
                    selected = selectedFamily == fam,
                    accent = SettingsThemeStyle.presetGroupAccent(fam, cs, lp),
                    role = Role.RadioButton,
                    onClick = { onSelectFamily(fam) },
                    modifier = Modifier.testTag("palette_family_${fam.name.lowercase()}"),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (group in groupsToRender) {
                val palettesInGroup = Palettes.ALL.filter { it.family() == group }
                if (palettesInGroup.isEmpty()) continue
                val groupAccent = SettingsThemeStyle.presetGroupAccent(group, cs, lp)
                val isExpanded = group.name in expandedGroupKeys
                val containsActive = !isMaterialYouActive && activeGroup == group
                val previewSwatches = remember(group, palettesInGroup, activePalette.key, containsActive) {
                    if (containsActive) {
                        listOf("bg", "surf", "pri", "sec", "sec2").map { Color(activePalette.c.getValue(it)) }
                    } else {
                        palettesInGroup.take(6).map { Color(it.c.getValue("pri")) }
                    }
                }

                val groupLook = LocalLinkpointLook.current
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = if (isExpanded) cs.surfaceContainer else cs.surfaceContainerLow,
                    contentColor = cs.onSurface,
                    border = resolvePresetGroupCardBorder(
                        look = groupLook,
                        containsActive = containsActive,
                        isExpanded = isExpanded,
                        groupAccent = groupAccent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        val groupLabel = stringResource(group.labelRes)
                        val groupClickLabel = if (isExpanded) {
                            stringResource(FeatureSettingsR.string.settings_appearance_minimize_group_action, groupLabel)
                        } else {
                            stringResource(FeatureSettingsR.string.settings_appearance_expand_group_action, groupLabel)
                        }
                        val groupStateDescription = if (isExpanded) {
                            viewerStringResource("settings_panel_state_expanded", "Expanded")
                        } else {
                            stringResource(FeatureSettingsR.string.settings_panel_state_minimized)
                        }
                        val groupInteractionSource = remember { MutableInteractionSource() }
                        val groupHeaderShape = if (isExpanded) RectangleShape else groupLook.cardShape
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minHeight = 56.dp)
                                .themedInteractiveState(
                                    interactionSource = groupInteractionSource,
                                    shape = groupHeaderShape,
                                )
                                .audioClickable(
                                    interactionSource = groupInteractionSource,
                                    indication = LocalIndication.current,
                                    role = Role.Button,
                                    onClickLabel = groupClickLabel,
                                    sound = if (!isExpanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
                                ) {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    val nextExpanded = !isExpanded
                                    expandedGroupKeys = if (nextExpanded) {
                                        expandedGroupKeys + group.name
                                    } else {
                                        expandedGroupKeys - group.name
                                    }
                                }
                                .semantics {
                                    stateDescription = groupStateDescription
                                }
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = groupLook,
                                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                                )
                                .testTag("preset_group_toggle_${group.name.lowercase()}"),
                        ) {
                            PresetGroupHeaderStrip(
                                family = group,
                                count = palettesInGroup.size,
                                expanded = isExpanded,
                                activePresetName = if (containsActive) activePalette.localizedName() else null,
                                previewColors = previewSwatches,
                                modifier = Modifier.testTag("preset_group_header_${group.name.lowercase()}"),
                            )
                        }

                        val groupMotion = rememberEffectiveLinkpointMotion()
                        AnimatedVisibility(
                            visible = isExpanded,
                            enter = groupMotion.expandEnterTransition(),
                            exit = groupMotion.shrinkExitTransition(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = LocalLinkpointDensity.current.listSpacing, end = LocalLinkpointDensity.current.listSpacing, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                AdaptiveTileGrid(
                                    items = palettesInGroup,
                                    minColumnWidth = 260.dp,
                                    maxColumns = 3,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { p, itemModifier ->
                                    PaletteRow(
                                        palette = p,
                                        groupAccent = groupAccent,
                                        selected = currentPaletteKey == p.key,
                                        onClick = {
                                            performHaptic(HapticEffect.CHIP_TAP)
                                            onSelectPalette(p.key)
                                        },
                                        modifier = itemModifier,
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

data class LayoutPackTileTypography(
    val formattedTitle: String,
    val titleStyle: TextStyle,
    val subtitleStyle: TextStyle,
)

fun resolveLayoutPackTileTypography(
    pack: LayoutPack,
    baseTitleStyle: TextStyle,
    baseSubtitleStyle: TextStyle,
    displayName: String = pack.name,
): LayoutPackTileTypography = LayoutPackTileTypography(
    formattedTitle = SettingsThemeStyle.formatTitle(displayName, pack, preserveProperNoun = true),
    titleStyle = baseTitleStyle.copy(
        fontFamily = pack.displayFontFamily,
        letterSpacing = pack.headerLetterSpacing.sp,
    ),
    subtitleStyle = baseSubtitleStyle.copy(
        fontFamily = pack.bodyFontFamily,
    ),
)

fun resolveLayoutPackPickerContainerColor(
    activeLayout: LayoutPack,
    colorScheme: ColorScheme,
): Color = if (
    LookResolver.chromeProfileFor(activeLayout).usesWireframeChromePolicy ||
    activeLayout.navChrome == NavChrome.SKEUOMORPH
) {
    colorScheme.surfaceContainer
} else {
    colorScheme.surfaceDim.copy(alpha = 0.45f)
}

fun resolveLayoutPackPickerContainerBevelRaised(
    activeLayout: LayoutPack,
): Boolean = activeLayout.navChrome != NavChrome.SKEUOMORPH

fun resolveLayoutPackTileBevelRaised(
    selected: Boolean,
): Boolean = !selected

fun resolveLayoutPackPickerContainerBorder(
    activeLayout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    containerColor: Color = resolveLayoutPackPickerContainerColor(activeLayout, colorScheme),
): BorderStroke? = if (LookResolver.chromeProfileFor(activeLayout).usesWireframeChromePolicy) {
    look.borderStroke(
        color = look.wireframeInactiveBorderColor(colorScheme),
        width = activeLayout.borderWidth,
        containerColor = containerColor,
    )
} else {
    null
}

fun layoutPackTileBorderWidth(
    activeLayout: LayoutPack,
    selected: Boolean,
): Dp = when {
    selected && activeLayout.navChrome == NavChrome.BRUTALIST -> activeLayout.borderWidth
    selected -> 2.dp
    activeLayout.navChrome == NavChrome.TOP_PIVOT -> 0.5.dp
    else -> activeLayout.borderWidth.coerceAtLeast(1.dp)
}

fun paletteRowSelectedBorderWidth(activeLayout: LayoutPack): Dp = if (activeLayout.navChrome == NavChrome.BRUTALIST) activeLayout.borderWidth else 2.dp

fun resolvePresetGroupCardBorder(
    look: ResolvedLook,
    containsActive: Boolean,
    isExpanded: Boolean,
    groupAccent: Color,
): BorderStroke? = if ((look.look.card == CardStyle.TONAL && !look.highContrast) || (!containsActive && !isExpanded)) {
    null
} else {
    look.borderStroke(
        color = look.brutalistAwareBorderColor(groupAccent, alpha = 0.72f),
        width = look.emphasisBorderWidth(1.5.dp),
    )
}

fun resolveLayoutPackTileBorder(
    activeLayout: LayoutPack,
    look: ResolvedLook,
    selected: Boolean,
    colorScheme: ColorScheme,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    val borderColor = if (selected || look.chromeProfile == ChromeProfile.TERMINAL_CRT) {
        colorScheme.primary
    } else {
        colorScheme.outlineVariant
    }
    look.borderStroke(borderColor, width = layoutPackTileBorderWidth(activeLayout, selected))
}

fun resolveMaterialYouPaletteTileBorder(
    look: ResolvedLook,
    selected: Boolean,
    colorScheme: ColorScheme,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    val borderColor = if (selected || look.chromeProfile == ChromeProfile.TERMINAL_CRT) {
        colorScheme.primary
    } else {
        colorScheme.outlineVariant
    }
    look.borderStroke(
        color = borderColor,
        width = if (selected) look.emphasisBorderWidth(2.dp) else 1.dp,
    )
}

fun resolvePaletteRowBorder(
    activeLayout: LayoutPack,
    look: ResolvedLook,
    selected: Boolean,
    groupAccent: Color,
): BorderStroke? = if (!selected || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
    null
} else {
    look.borderStroke(
        color = groupAccent,
        width = paletteRowSelectedBorderWidth(activeLayout),
    )
}

@Composable
private fun LayoutPackTile(
    pack: LayoutPack,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLayout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val containerColor = when {
        selected -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        activeLayout.navChrome == NavChrome.LCARS_SPLIT_FRAME -> cs.surfaceContainerLow
        else -> cs.surfaceContainerLow
    }

    val tileLook = LocalLinkpointLook.current
    val tileInteractionSource = remember { MutableInteractionSource() }
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(tileLook.tileShape)
            .themedInteractiveState(
                interactionSource = tileInteractionSource,
                shape = tileLook.tileShape,
            )
            .audioSelectable(
                selected = selected,
                interactionSource = tileInteractionSource,
                indication = LocalIndication.current,
                onClick = onClick,
                role = Role.RadioButton,
                // ui-audio-quiet: layout pack selection dispatches pack-switch audio centrally
                sound = null,
            )
            .testTag("layout_pack_${pack.key}"),
        containerColor = containerColor,
        contentColor = cs.onSurface,
        bevelRaised = resolveLayoutPackTileBevelRaised(selected),
        border = resolveLayoutPackTileBorder(
            activeLayout = activeLayout,
            look = tileLook,
            selected = selected,
            colorScheme = cs,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LayoutWireframePreview(
                    chrome = pack.navChrome,
                    selected = selected,
                    modifier = Modifier.size(width = 48.dp, height = 32.dp),
                )
                if (selected) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = SettingsThemeStyle.badgeShape(activeLayout),
                        containerColor = contentCs.primary,
                        contentColor = contentCs.onPrimary,
                    ) {
                        Icon(
                            LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(3.dp)
                                .size(14.dp),
                        )
                    }
                }
            }
            val tileTypography = resolveLayoutPackTileTypography(
                pack = pack,
                baseTitleStyle = MaterialTheme.typography.labelLarge,
                baseSubtitleStyle = MaterialTheme.typography.labelSmall,
                displayName = pack.localizedName(),
            )
            Text(
                text = tileTypography.formattedTitle,
                style = tileTypography.titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pack.localizedSubtitle(),
                style = tileTypography.subtitleStyle,
                color = contentCs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
