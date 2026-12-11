package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.FeaturedDesignCombo
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.supportsGlassEffects
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedLiquidGlass

private val PRESET_GROUP_ORDER =
    listOf(
        PaletteFamily.TERMINAL_NEON,
        PaletteFamily.CONSOLE_AMBER,
        PaletteFamily.METAL_JEWEL,
        PaletteFamily.DAYLIGHT,
    )

/**
 * Reusable Layout Pack + Colour Pack switcher rendered inside a [ModalBottomSheet],
 * accessible from both the Login screen and the main viewer header so users can
 * test any layout pack × colour pack live in place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceBottomSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val paletteKey by host.palette.collectAsState()
    val layoutKey by host.layout.collectAsState()
    val crtEffectsEnabled by host.crtEffectsEnabled.collectAsState()
    val glassEffectsEnabled by host.glassEffectsEnabled.collectAsState()
    var family by remember { mutableStateOf(PaletteFamily.ALL) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activePalette = Palettes.byKey(paletteKey)
    val activeLayout = LayoutPacks.byKey(layoutKey)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .navigationBarsPadding()
                    .fillMaxHeight(0.84f),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = SettingsThemeStyle.formatTitle("Theme, Layout & Preset Groups", activeLayout),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "${activeLayout.name} · ${activePalette.name} · ${activePalette.family().label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("appearance_sheet_close"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close appearance sheet")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                appearanceSettingsItems(
                    currentLayoutKey = layoutKey,
                    currentPaletteKey = paletteKey,
                    crtEffectsEnabled = crtEffectsEnabled,
                    glassEffectsEnabled = glassEffectsEnabled,
                    selectedFamily = family,
                    onSelectFamily = { family = it },
                    onSelectLayout = host::setLayout,
                    onSelectPalette = host::setPalette,
                    onToggleCrtEffects = host::setCrtEffectsEnabled,
                    onToggleGlassEffects = host::setGlassEffectsEnabled,
                )
            }
        }
    }
}

/**
 * Compact Appearance & Theme Studio launcher card for [SettingsScreen].
 * Displays the miniature layout wireframe, active layout pack, palette, and CRT status,
 * and opens [AppearanceBottomSheet] for full pack/palette selection.
 */
@Composable
internal fun AppearanceStudioLauncherCard(
    currentLayoutKey: String,
    currentPaletteKey: String,
    crtEffectsEnabled: Boolean,
    onOpenStudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activePalette = Palettes.byKey(currentPaletteKey)
    val activeLayout = LayoutPacks.byKey(currentLayoutKey)
    val activeGroup = activePalette.family()
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp)
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)
    val modeLabel = if (activePalette.light) "Light" else "Dark"
    val crtLabel = if (crtEffectsEnabled) "CRT On" else "CRT Off"

    ThemedToolPanel(
        title = "Theme & Layout Studio",
        subtitle = "${activeLayout.name} · ${activePalette.name} ($modeLabel) · $crtLabel",
        accentColor = panelAccent,
        modifier = modifier.testTag("settings_appearance_launcher_card"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LayoutWireframePreview(
                chrome = activeLayout.navChrome,
                selected = true,
                modifier = Modifier.size(width = 64.dp, height = 48.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "${activeLayout.name} · ${activePalette.name}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsAccentBadge(text = activeGroup.label, accent = cs.secondary)
                    SettingsAccentBadge(
                        text = crtLabel,
                        accent = if (crtEffectsEnabled) lp.ok else cs.onSurfaceVariant,
                    )
                }
            }
        }
        FilledTonalButton(
            onClick = onOpenStudio,
            shape = buttonShape,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_open_appearance_studio"),
        ) {
            Icon(Icons.Filled.Palette, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Open Theme & Layout Studio")
        }
    }
}

/**
 * Shared LazyColumn sections for Layout Packs and Colour Packs (grouped by preset group).
 * Used by [AppearanceBottomSheet].
 */
fun LazyListScope.appearanceSettingsItems(
    currentLayoutKey: String,
    currentPaletteKey: String,
    selectedFamily: PaletteFamily,
    onSelectFamily: (PaletteFamily) -> Unit,
    onSelectLayout: (String) -> Unit,
    onSelectPalette: (String) -> Unit,
    crtEffectsEnabled: Boolean = true,
    onToggleCrtEffects: ((Boolean) -> Unit)? = null,
    glassEffectsEnabled: Boolean = true,
    onToggleGlassEffects: ((Boolean) -> Unit)? = null,
) {
    item(key = "live_design_preview") {
        val activeLayout = LayoutPacks.byKey(currentLayoutKey)
        val activePalette = Palettes.byKey(currentPaletteKey)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveDesignPreviewCard(
                activeLayout = activeLayout,
                activePalette = activePalette,
                crtEffectsEnabled = crtEffectsEnabled,
                glassEffectsEnabled = glassEffectsEnabled,
            )
            FeaturedDesignCombosStrip(
                currentLayoutKey = currentLayoutKey,
                currentPaletteKey = currentPaletteKey,
                onSelectCombo = { combo ->
                    onSelectLayout(combo.layoutKey)
                    onSelectPalette(combo.paletteKey)
                },
            )
        }
    }

    item(key = "section_layout_packs") {
        AppearanceLayoutPackSection(
            currentLayoutKey = currentLayoutKey,
            crtEffectsEnabled = crtEffectsEnabled,
            glassEffectsEnabled = glassEffectsEnabled,
            onSelectLayout = onSelectLayout,
            onToggleCrtEffects = onToggleCrtEffects,
            onToggleGlassEffects = onToggleGlassEffects,
        )
    }

    item(key = "divider_layout_palette") {
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }

    item(key = "section_colour_packs") {
        AppearanceColourPackSection(
            currentPaletteKey = currentPaletteKey,
            selectedFamily = selectedFamily,
            onSelectFamily = onSelectFamily,
            onSelectPalette = onSelectPalette,
        )
    }
}

/** Live visual card showing the currently selected Layout Pack × Palette and optional CRT overlay. */
@Composable
private fun LiveDesignPreviewCard(
    activeLayout: LayoutPack,
    activePalette: PaletteDef,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val previewShape = MaterialTheme.shapes.medium
    val chrome = activeLayout.navChrome
    val isPipBoy = chrome == NavChrome.PIP_BOY
    val supportsGlass = chrome.supportsGlassEffects()

    val cardModifier =
        when (chrome) {
            NavChrome.LIQUID_GLASS -> {
                Modifier
                    .fillMaxWidth()
                    .themedLiquidGlass(
                        cornerRadius = activeLayout.cornerMedium,
                        alpha = 0.80f,
                        refractionStrength = 1.0f,
                    )
            }

            NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> {
                Modifier
                    .fillMaxWidth()
                    .bevel3DFrame(raised = true, thickness = 2.dp)
            }

            NavChrome.FRUTIGER_AERO -> {
                Modifier
                    .fillMaxWidth()
                    .frutigerAeroGloss(cornerRadius = 12.dp, tint = cs.surfaceContainerHigh)
            }

            else -> {
                Modifier.fillMaxWidth()
            }
        }

    val hasSpecialChromeBorder =
        chrome == NavChrome.LIQUID_GLASS ||
            chrome == NavChrome.WINAMP_CLASSIC ||
            chrome == NavChrome.WIN95_CLASSIC
    Surface(
        shape = previewShape,
        color = if (chrome == NavChrome.LIQUID_GLASS) Color.Transparent else cs.surfaceContainer,
        border =
            if (hasSpecialChromeBorder) {
                null
            } else {
                BorderStroke(activeLayout.borderWidth.coerceAtLeast(1.dp), cs.primary.copy(alpha = 0.65f))
            },
        modifier = cardModifier.testTag("appearance_live_preview_card"),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (chrome == NavChrome.PSP_XMB) {
                XmbSilkWaveBackdrop(modifier = Modifier.matchParentSize())
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LayoutWireframePreview(
                    chrome = chrome,
                    selected = true,
                    modifier = Modifier.size(width = 72.dp, height = 48.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (chrome == NavChrome.MAC_AQUA) {
                            MacAquaTrafficLights()
                        }
                        val titleText =
                            if (isPipBoy) {
                                "[ ${activeLayout.name} · ${activePalette.name} ]"
                            } else {
                                "${activeLayout.name} · ${activePalette.name}"
                            }
                        Text(
                            text =
                                SettingsThemeStyle.formatTitle(
                                    titleText,
                                    activeLayout,
                                ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = activeLayout.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chrome == NavChrome.WINAMP_CLASSIC) {
                        WinampEqVisualizer(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(14.dp),
                            bars = 12,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsAccentBadge(text = activePalette.family().label, accent = cs.secondary)
                        when {
                            isPipBoy -> {
                                SettingsAccentBadge(
                                    text = if (crtEffectsEnabled) "CRT ON" else "CRT OFF",
                                    accent = if (crtEffectsEnabled) lp.ok else cs.onSurfaceVariant,
                                )
                            }

                            supportsGlass -> {
                                SettingsAccentBadge(
                                    text = if (glassEffectsEnabled) "GLASS ON" else "GLASS OFF",
                                    accent = if (glassEffectsEnabled) lp.info else cs.onSurfaceVariant,
                                )
                            }

                            else -> {
                                SettingsAccentBadge(
                                    text = if (activePalette.light) "Daylight" else "Dark",
                                    accent = lp.info,
                                )
                            }
                        }
                    }
                }
            }
            if (isPipBoy && crtEffectsEnabled) {
                CrtScanlineOverlay(
                    enabled = true,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

/** One-tap curated design combos (Pip-Boy 3000, Mojave Amber, Stargate Atlantis, Liquid Glass, etc.). */
@Composable
private fun FeaturedDesignCombosStrip(
    currentLayoutKey: String,
    currentPaletteKey: String,
    onSelectCombo: (FeaturedDesignCombo) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ThemedSectionTitle("Featured Design Combos")
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("appearance_featured_combos"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (combo in LayoutPacks.FEATURED_COMBOS) {
                val comboPalette = Palettes.byKey(combo.paletteKey)
                val isSelected = currentLayoutKey == combo.layoutKey && currentPaletteKey == combo.paletteKey
                val shape = SettingsThemeStyle.buttonShape(layout)
                Surface(
                    shape = shape,
                    color = if (isSelected) cs.primaryContainer.copy(alpha = 0.65f) else cs.surfaceContainerLow,
                    border =
                        BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) cs.primary else cs.outlineVariant,
                        ),
                    modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(shape)
                            .clickable(role = Role.Button) {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onSelectCombo(combo)
                            }.testTag("featured_combo_${combo.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            for (tok in listOf("bg", "pri", "sec")) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(10.dp)
                                            .clip(MaterialTheme.shapes.extraSmall)
                                            .background(Color(comboPalette.c.getValue(tok)))
                                            .border(0.5.dp, cs.outlineVariant, MaterialTheme.shapes.extraSmall),
                                )
                            }
                        }
                        Text(
                            text = SettingsThemeStyle.formatTitle(combo.label, layout),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) cs.onPrimaryContainer else cs.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppearanceLayoutPackSection(
    currentLayoutKey: String,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
    onSelectLayout: (String) -> Unit,
    onToggleCrtEffects: ((Boolean) -> Unit)? = null,
    onToggleGlassEffects: ((Boolean) -> Unit)? = null,
) {
    val performHaptic = rememberHapticPerformer()
    val activeChrome = LayoutPacks.byKey(currentLayoutKey).navChrome
    val isPipBoy = activeChrome == NavChrome.PIP_BOY
    val supportsGlass = activeChrome.supportsGlassEffects()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemedSectionTitle("Layout Pack (${LayoutPacks.ALL.size})")
        Text(
            text =
                "Structural geometry, framing, typography and navigation chrome — " +
                    "pairs independently with any of the ${Palettes.ALL.size} colour presets.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedVisibility(
            visible = isPipBoy && onToggleCrtEffects != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            if (onToggleCrtEffects != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedSwitchRow(
                        title = "CRT scanlines & phosphor vignette",
                        summary = "Subtle retro CRT texture over Pip-Boy chrome",
                        checked = crtEffectsEnabled,
                        onCheckedChange = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onToggleCrtEffects(it)
                        },
                        modifier =
                            Modifier
                                .padding(horizontal = 8.dp)
                                .testTag("appearance_crt_scanlines_switch"),
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = supportsGlass && onToggleGlassEffects != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            if (onToggleGlassEffects != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedSwitchRow(
                        title = "Refractive glass & specular blur",
                        summary = "AGSL fluid refraction on Android 13+ with crisp specular glass fallback",
                        checked = glassEffectsEnabled,
                        onCheckedChange = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onToggleGlassEffects(it)
                        },
                        modifier =
                            Modifier
                                .padding(horizontal = 8.dp)
                                .testTag("appearance_glass_effects_switch"),
                    )
                }
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (pair in LayoutPacks.ALL.chunked(2)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (pack in pair) {
                        LayoutPackTile(
                            pack = pack,
                            selected = currentLayoutKey == pack.key,
                            onClick = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                onSelectLayout(pack.key)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AppearanceColourPackSection(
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
    val activeGroup = activePalette.family()

    // All colour preset groups start minimized and clearly labelled; users expand any group on demand.
    var expandedGroupKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val groupsToRender =
        if (selectedFamily == PaletteFamily.ALL) {
            PRESET_GROUP_ORDER
        } else {
            listOf(selectedFamily)
        }
    val allVisibleExpanded = groupsToRender.isNotEmpty() && groupsToRender.all { it.name in expandedGroupKeys }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = "Colour Presets (${Palettes.ALL.size})",
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    expandedGroupKeys =
                        if (allVisibleExpanded) {
                            expandedGroupKeys.filterNot { k -> groupsToRender.any { it.name == k } }
                        } else {
                            (expandedGroupKeys + groupsToRender.map { it.name }).distinct()
                        }
                },
                modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("colour_presets_expand_all_toggle"),
            ) {
                Text(
                    text = if (allVisibleExpanded) "Minimize all" else "Expand all",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        // Compact active colour preset indicator visible even when all preset groups are minimized.
        Surface(
            shape = MaterialTheme.shapes.small,
            color = cs.surfaceContainerLow,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("colour_presets_active_summary"),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier =
                                Modifier
                                    .size(14.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(Color(activePalette.c.getValue(k)))
                                    .border(0.75.dp, cs.outlineVariant, MaterialTheme.shapes.extraSmall),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Active: ${SettingsThemeStyle.formatTitle(activePalette.name, layout)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${activeGroup.label} · Tap any preset group below to expand",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (fam in PaletteFamily.entries) {
                ThemedHudChip(
                    label = fam.label,
                    selected = selectedFamily == fam,
                    accent = SettingsThemeStyle.presetGroupAccent(fam, cs, lp),
                    role = Role.RadioButton,
                    onClick = { onSelectFamily(fam) },
                    modifier = Modifier.testTag("palette_family_${fam.name.lowercase()}"),
                )
            }
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (group in groupsToRender) {
                val palettesInGroup = Palettes.ALL.filter { it.family() == group }
                if (palettesInGroup.isEmpty()) continue
                val groupAccent = SettingsThemeStyle.presetGroupAccent(group, cs, lp)
                val isExpanded = group.name in expandedGroupKeys
                val containsActive = activeGroup == group
                val previewSwatches =
                    remember(group, palettesInGroup, activePalette.key, containsActive) {
                        if (containsActive) {
                            listOf("bg", "surf", "pri", "sec", "sec2").map { Color(activePalette.c.getValue(it)) }
                        } else {
                            palettesInGroup.take(6).map { Color(it.c.getValue("pri")) }
                        }
                    }

                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (isExpanded) cs.surfaceContainer else cs.surfaceContainerLow,
                    contentColor = cs.onSurface,
                    border =
                        BorderStroke(
                            width = if (containsActive || isExpanded) 1.5.dp else 1.dp,
                            color =
                                if (containsActive || isExpanded) {
                                    groupAccent.copy(alpha = 0.72f)
                                } else {
                                    cs.outlineVariant
                                },
                        ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel =
                                            if (isExpanded) {
                                                "Minimize ${group.label}"
                                            } else {
                                                "Expand ${group.label}"
                                            },
                                    ) {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        expandedGroupKeys =
                                            if (isExpanded) {
                                                expandedGroupKeys - group.name
                                            } else {
                                                expandedGroupKeys + group.name
                                            }
                                    }.semantics {
                                        stateDescription = if (isExpanded) "Expanded" else "Minimized"
                                    }.padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("preset_group_toggle_${group.name.lowercase()}"),
                        ) {
                            PresetGroupHeaderStrip(
                                family = group,
                                count = palettesInGroup.size,
                                expanded = isExpanded,
                                activePresetName = if (containsActive) activePalette.name else null,
                                previewColors = previewSwatches,
                                modifier = Modifier.testTag("preset_group_header_${group.name.lowercase()}"),
                            )
                        }

                        AnimatedVisibility(
                            visible = isExpanded,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                                for (p in palettesInGroup) {
                                    PaletteRow(
                                        palette = p,
                                        groupAccent = groupAccent,
                                        selected = currentPaletteKey == p.key,
                                        onClick = {
                                            performHaptic(HapticEffect.CHIP_TAP)
                                            onSelectPalette(p.key)
                                        },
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

@Composable
private fun LayoutPackTile(
    pack: LayoutPack,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLayout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val borderColor = if (selected) cs.primary else cs.outlineVariant
    val containerColor =
        when {
            selected && activeLayout.navChrome == NavChrome.LCARS_SPLIT_FRAME -> cs.primaryContainer.copy(alpha = 0.45f)
            selected -> cs.primaryContainer.copy(alpha = 0.35f)
            activeLayout.navChrome == NavChrome.LCARS_SPLIT_FRAME -> cs.surfaceContainerLow
            else -> cs.surfaceContainerLow
        }
    val borderWidth =
        when {
            selected -> 2.dp
            activeLayout.navChrome == NavChrome.TOP_PIVOT -> 0.5.dp
            else -> activeLayout.borderWidth.coerceAtLeast(1.dp)
        }

    Surface(
        modifier =
            modifier
                .defaultMinSize(minHeight = 96.dp)
                .clip(MaterialTheme.shapes.medium)
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.RadioButton,
                ).testTag("layout_pack_${pack.key}"),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = cs.onSurface,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                    Surface(
                        shape = SettingsThemeStyle.badgeShape(activeLayout),
                        color = cs.primary,
                        contentColor = cs.onPrimary,
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier =
                                Modifier
                                    .padding(3.dp)
                                    .size(14.dp),
                        )
                    }
                }
            }
            Text(
                text = SettingsThemeStyle.formatTitle(pack.name, activeLayout),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pack.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Miniature schematic showing where navigation & chrome live for each layout pack. */
@Composable
private fun LayoutWireframePreview(
    chrome: NavChrome,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val frameBg = if (chrome == NavChrome.LCARS_SPLIT_FRAME) Color.Black else cs.background
    val accent = if (selected) cs.primary else cs.secondary
    val muted = cs.outlineVariant
    val surface = cs.surfaceVariant

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r =
            when (chrome) {
                NavChrome.BOTTOM_DOCK -> CornerRadius(6f, 6f)
                NavChrome.ORBITAL_HUD, NavChrome.LIQUID_GLASS -> CornerRadius(10f, 10f)
                NavChrome.M3_EXPRESSIVE -> CornerRadius(9f, 9f)
                NavChrome.LCARS_SPLIT_FRAME -> CornerRadius(8f, 8f)
                NavChrome.COMPACT_DOCK, NavChrome.STARGATE_COMMAND -> CornerRadius(3f, 3f)
                NavChrome.TOP_PIVOT, NavChrome.BOTTOM_EDITORIAL -> CornerRadius(0f, 0f)
                else -> CornerRadius(2f, 2f)
            }
        drawRoundRect(color = frameBg, cornerRadius = r)
        when (chrome) {
            NavChrome.BOTTOM_DOCK -> {
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(3f, 3f),
                    size = Size(w - 6f, h - 13f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(6f, h - 8f),
                    size = Size(w - 12f, 5f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }

            NavChrome.ORBITAL_HUD -> {
                drawRoundRect(
                    color = muted,
                    topLeft = Offset(8f, 2f),
                    size = Size(w - 16f, 3f),
                    cornerRadius = CornerRadius(3f, 3f),
                )
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(3f, 7f),
                    size = Size(w - 6f, h - 15f),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(9f, h - 6f),
                    size = Size(w - 18f, 4f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }

            NavChrome.COMPACT_DOCK -> {
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 3f))
                drawRect(color = surface, topLeft = Offset(2f, 6f), size = Size(w - 4f, h - 12f))
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(4f, h - 5f),
                    size = Size(w - 8f, 3f),
                    cornerRadius = CornerRadius(2f, 2f),
                )
            }

            NavChrome.BOTTOM_TERMINAL -> {
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 5f))
                drawRect(color = surface, topLeft = Offset(2f, 9f), size = Size(w - 4f, h - 18f))
                drawRect(color = accent, topLeft = Offset(2f, h - 7f), size = Size(w - 4f, 5f))
            }

            NavChrome.LCARS_SPLIT_FRAME -> {
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(2f, 2f),
                    size = Size(w - 4f, 6f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(2f, 2f),
                    size = Size(11f, h * 0.48f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRoundRect(
                    color = cs.tertiary,
                    topLeft = Offset(2f, h * 0.56f),
                    size = Size(11f, h * 0.40f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRect(color = surface, topLeft = Offset(16f, 11f), size = Size(w - 18f, h - 13f))
            }

            NavChrome.TOP_PIVOT -> {
                drawRect(color = accent, topLeft = Offset(2f, 3f), size = Size(w * 0.45f, 4f))
                drawRect(color = muted, topLeft = Offset(w * 0.52f, 3f), size = Size(w * 0.35f, 4f))
                drawRect(color = accent, topLeft = Offset(2f, 9f), size = Size(w * 0.35f, 2f))
                drawRect(color = surface, topLeft = Offset(2f, 13f), size = Size(w - 4f, h - 15f))
            }

            NavChrome.LEFT_RAIL -> {
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(10f, h - 4f))
                drawLine(color = muted, start = Offset(14f, 2f), end = Offset(14f, h - 2f), strokeWidth = 1.5f)
                drawRect(color = surface, topLeft = Offset(16f, 2f), size = Size(w - 18f, h - 4f))
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                drawLine(color = accent, start = Offset(3f, 7f), end = Offset(w - 3f, 7f), strokeWidth = 1.5f)
                drawRect(color = surface, topLeft = Offset(3f, 10f), size = Size(w - 6f, h - 18f))
                drawLine(color = accent, start = Offset(3f, h - 6f), end = Offset(w - 3f, h - 6f), strokeWidth = 2f)
            }

            NavChrome.PIP_BOY -> {
                // Notched top CRT tab bar + phosphor scanline screen + segmented bottom telemetry footer
                drawLine(color = accent, start = Offset(2f, 7f), end = Offset(w - 2f, 7f), strokeWidth = 1.5f)
                drawRect(color = accent, topLeft = Offset(4f, 3f), size = Size(w * 0.28f, 4f))
                drawRect(color = surface, topLeft = Offset(2f, 9f), size = Size(w - 4f, h - 16f))
                drawLine(
                    color = accent.copy(alpha = 0.25f),
                    start = Offset(3f, h * 0.42f),
                    end =
                        Offset(
                            w - 3f,
                            h * 0.42f,
                        ),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = accent.copy(alpha = 0.25f),
                    start = Offset(3f, h * 0.58f),
                    end =
                        Offset(
                            w - 3f,
                            h * 0.58f,
                        ),
                    strokeWidth = 1f,
                )
                // 3 bottom segmented telemetry blocks
                val segW = (w - 8f) / 3f
                for (i in 0..2) {
                    drawRect(
                        color =
                            if (i ==
                                0
                            ) {
                                accent
                            } else {
                                muted
                            },
                        topLeft = Offset(2f + i * (segW + 2f), h - 5f),
                        size = Size(segW, 3f),
                    )
                }
            }

            NavChrome.STARGATE_COMMAND -> {
                // 7-chevron strip at top + angular viewport + tactical bottom dock
                val segW = (w - 10f) / 7f
                for (i in 0..6) {
                    drawRect(
                        color =
                            if (i ==
                                2
                            ) {
                                accent
                            } else {
                                muted
                            },
                        topLeft = Offset(2f + i * (segW + 1f), 2f),
                        size = Size(segW, 3f),
                    )
                }
                drawRect(color = surface, topLeft = Offset(2f, 7f), size = Size(w - 4f, h - 14f))
                drawRect(color = accent, topLeft = Offset(2f, h - 5f), size = Size(w - 4f, 3f))
            }

            NavChrome.LIQUID_GLASS -> {
                // Floating translucent capsule canopy + floating capsule dock island
                drawRoundRect(
                    color = accent.copy(alpha = 0.45f),
                    topLeft = Offset(5f, 2f),
                    size = Size(w - 10f, 5f),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(3f, 9f),
                    size = Size(w - 6f, h - 17f),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(6f, h - 7f),
                    size = Size(w - 12f, 5f),
                    cornerRadius = CornerRadius(8f, 8f),
                )
            }

            NavChrome.M3_EXPRESSIVE -> {
                // Sculpted rounded viewport + bold oversized pill indicator inside bottom NavigationBar
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(2f, 3f),
                    size = Size(w - 4f, h - 11f),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                drawRect(color = muted.copy(alpha = 0.5f), topLeft = Offset(2f, h - 7f), size = Size(w - 4f, 5f))
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(w * 0.16f, h - 6f),
                    size = Size(w * 0.28f, 3.5f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }

            NavChrome.WINAMP_CLASSIC -> {
                // Beveled dark player deck + glowing green LCD EQ spectrum + bottom transport keys
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 4f))
                drawRect(color = Color.Black, topLeft = Offset(3f, 7f), size = Size(w - 6f, h - 15f))
                val barW = (w - 14f) / 6f
                val heights = floatArrayOf(0.55f, 0.85f, 0.65f, 0.95f, 0.50f, 0.72f)
                for (i in 0..5) {
                    val bh = (h - 19f) * heights[i]
                    drawRect(color = accent, topLeft = Offset(5f + i * (barW + 1f), h - 9f - bh), size = Size(barW, bh))
                }
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 4f))
            }

            NavChrome.WIN95_CLASSIC -> {
                // Classic blue titlebar + beveled 3D window + bottom Start taskbar
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 5f))
                drawRect(color = surface, topLeft = Offset(2f, 8f), size = Size(w - 4f, h - 15f))
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f))
                drawRect(color = accent, topLeft = Offset(3f, h - 5f), size = Size(w * 0.26f, 3f))
            }

            NavChrome.FRUTIGER_AERO -> {
                // Wet-glass Aurora reflection band + glossy orb bottom taskbar
                drawRoundRect(
                    color = accent.copy(alpha = 0.55f),
                    topLeft = Offset(2f, 2f),
                    size = Size(w - 4f, 6f),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(3f, 9f),
                    size = Size(w - 6f, h - 16f),
                    cornerRadius = CornerRadius(5f, 5f),
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.45f),
                    topLeft = Offset(2f, h - 6f),
                    size = Size(w - 4f, 5f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawCircle(color = accent, radius = 3.2f, center = Offset(8f, h - 3.5f))
            }

            NavChrome.PSP_XMB -> {
                // Flowing sine ribbon backdrop + horizontal floating icon cross-bar
                val wave =
                    Path().apply {
                        moveTo(2f, h * 0.65f)
                        cubicTo(w * 0.35f, h * 0.35f, w * 0.65f, h * 0.85f, w - 2f, h * 0.50f)
                    }
                drawPath(path = wave, color = accent.copy(alpha = 0.65f), style = Stroke(width = 2f))
                for (i in 0..4) {
                    drawCircle(
                        color = if (i == 2) accent else muted,
                        radius = if (i == 2) 3.2f else 2f,
                        center = Offset(7f + i * ((w - 14f) / 4f), 9f),
                    )
                }
            }

            NavChrome.MAC_AQUA -> {
                // Brushed pinstripe header with 3 traffic lights + floating bottom Aqua dock
                drawRoundRect(
                    color = muted.copy(alpha = 0.7f),
                    topLeft = Offset(2f, 2f),
                    size = Size(w - 4f, 6f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawCircle(color = cs.error, radius = 1.6f, center = Offset(6f, 5f))
                drawCircle(color = cs.tertiary, radius = 1.6f, center = Offset(10.5f, 5f))
                drawCircle(color = cs.primary, radius = 1.6f, center = Offset(15f, 5f))
                drawRoundRect(
                    color = surface,
                    topLeft = Offset(3f, 10f),
                    size = Size(w - 6f, h - 17f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.7f),
                    topLeft = Offset(7f, h - 6f),
                    size = Size(w - 14f, 4.5f),
                    cornerRadius = CornerRadius(4f, 4f),
                )
            }
        }
    }
}

@Composable
private fun PaletteRow(
    palette: PaletteDef,
    groupAccent: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val activeLayout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val borderColor = if (selected) groupAccent else cs.outlineVariant
    val bgColor = if (selected) cs.primaryContainer.copy(alpha = 0.30f) else cs.surfaceContainerLow

    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp),
        shape = MaterialTheme.shapes.small,
        color = bgColor,
        contentColor = cs.onSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
    ) {
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(palette.name, activeLayout),
            summary = palette.note,
            selected = selected,
            onClick = onClick,
            modifier =
                Modifier
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("palette_${palette.key}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier =
                                Modifier
                                    .size(18.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(Color(palette.c.getValue(k)))
                                    .border(0.75.dp, cs.outlineVariant, MaterialTheme.shapes.extraSmall),
                        )
                    }
                }
            },
            titleAccessory = {
                Icon(
                    imageVector = if (palette.light) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                    contentDescription = if (palette.light) "Light palette" else "Dark palette",
                    modifier = Modifier.size(13.dp),
                    tint = if (selected) groupAccent else cs.onSurfaceVariant,
                )
            },
        )
    }
}
