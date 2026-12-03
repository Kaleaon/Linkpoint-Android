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
import androidx.compose.foundation.layout.*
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.*
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberHapticPerformer

private val PRESET_GROUP_ORDER = listOf(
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
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .navigationBarsPadding()
                .fillMaxHeight(0.84f),
        ) {
            Row(
                modifier = Modifier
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
                    modifier = Modifier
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
                    selectedFamily = family,
                    onSelectFamily = { family = it },
                    onSelectLayout = host::setLayout,
                    onSelectPalette = host::setPalette,
                )
            }
        }
    }
}

/**
 * Full-panel Appearance & Theme Preset Group card for [SettingsScreen], styled by the
 * active [LayoutPack] chrome and [PaletteFamily] preset group accent.
 */
@Composable
fun AppearanceSettingsPanel(
    currentLayoutKey: String,
    currentPaletteKey: String,
    selectedFamily: PaletteFamily,
    onSelectFamily: (PaletteFamily) -> Unit,
    onSelectLayout: (String) -> Unit,
    onSelectPalette: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activePalette = Palettes.byKey(currentPaletteKey)
    val activeLayout = LayoutPacks.byKey(currentLayoutKey)
    val activeGroup = activePalette.family()
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp)

    ThemedToolPanel(
        title = "Theme, Layout & Preset Groups",
        subtitle = "${activeLayout.name} · ${activePalette.name} (${activeGroup.label})",
        accentColor = panelAccent,
    ) {
        AppearanceLayoutPackSection(
            currentLayoutKey = currentLayoutKey,
            onSelectLayout = onSelectLayout,
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = cs.outlineVariant.copy(alpha = 0.65f),
        )
        AppearanceColourPackSection(
            currentPaletteKey = currentPaletteKey,
            selectedFamily = selectedFamily,
            onSelectFamily = onSelectFamily,
            onSelectPalette = onSelectPalette,
        )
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
) {
    item(key = "section_layout_packs") {
        AppearanceLayoutPackSection(
            currentLayoutKey = currentLayoutKey,
            onSelectLayout = onSelectLayout,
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

@Composable
private fun AppearanceLayoutPackSection(
    currentLayoutKey: String,
    onSelectLayout: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemedSectionTitle("Layout Pack")
        Text(
            text = "Structural geometry, framing, typography and navigation chrome — pairs independently with any colour preset group.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(
            modifier = Modifier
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
                            onClick = { onSelectLayout(pack.key) },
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

    val groupsToRender = if (selectedFamily == PaletteFamily.ALL) {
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
                    expandedGroupKeys = if (allVisibleExpanded) {
                        expandedGroupKeys.filterNot { k -> groupsToRender.any { it.name == k } }
                    } else {
                        (expandedGroupKeys + groupsToRender.map { it.name }).distinct()
                    }
                },
                modifier = Modifier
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
            modifier = Modifier
                .fillMaxWidth()
                .testTag("colour_presets_active_summary"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier = Modifier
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
            modifier = Modifier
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
            modifier = Modifier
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
                val previewSwatches = remember(group, palettesInGroup, activePalette.key, containsActive) {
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
                    border = BorderStroke(
                        width = if (containsActive || isExpanded) 1.5.dp else 1.dp,
                        color = if (containsActive || isExpanded) groupAccent.copy(alpha = 0.72f) else cs.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minHeight = 56.dp)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = if (isExpanded) "Minimize ${group.label}" else "Expand ${group.label}",
                                ) {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    expandedGroupKeys = if (isExpanded) {
                                        expandedGroupKeys - group.name
                                    } else {
                                        expandedGroupKeys + group.name
                                    }
                                }
                                .semantics {
                                    stateDescription = if (isExpanded) "Expanded" else "Minimized"
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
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
                                modifier = Modifier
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
    val containerColor = when {
        selected && activeLayout.navChrome == NavChrome.LCARS_SPLIT_FRAME -> cs.primaryContainer.copy(alpha = 0.45f)
        selected -> cs.primaryContainer.copy(alpha = 0.35f)
        activeLayout.navChrome == NavChrome.LCARS_SPLIT_FRAME -> cs.surfaceContainerLow
        else -> cs.surfaceContainerLow
    }
    val borderWidth = when {
        selected -> 2.dp
        activeLayout.navChrome == NavChrome.TOP_PIVOT -> 0.5.dp
        else -> activeLayout.borderWidth.coerceAtLeast(1.dp)
    }

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(MaterialTheme.shapes.medium)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .testTag("layout_pack_${pack.key}"),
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
                            modifier = Modifier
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
        val r = when (chrome) {
            NavChrome.BOTTOM_DOCK -> CornerRadius(6f, 6f)
            NavChrome.ORBITAL_HUD -> CornerRadius(9f, 9f)
            NavChrome.LCARS_SPLIT_FRAME -> CornerRadius(8f, 8f)
            NavChrome.COMPACT_DOCK -> CornerRadius(3f, 3f)
            NavChrome.TOP_PIVOT, NavChrome.BOTTOM_EDITORIAL -> CornerRadius(0f, 0f)
            else -> CornerRadius(2f, 2f)
        }
        drawRoundRect(color = frameBg, cornerRadius = r)
        when (chrome) {
            NavChrome.BOTTOM_DOCK -> {
                drawRoundRect(color = surface, topLeft = Offset(3f, 3f), size = Size(w - 6f, h - 13f), cornerRadius = CornerRadius(4f, 4f))
                drawRoundRect(color = accent, topLeft = Offset(6f, h - 8f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(4f, 4f))
            }
            NavChrome.ORBITAL_HUD -> {
                drawRoundRect(color = muted, topLeft = Offset(8f, 2f), size = Size(w - 16f, 3f), cornerRadius = CornerRadius(3f, 3f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 7f), size = Size(w - 6f, h - 15f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = accent, topLeft = Offset(9f, h - 6f), size = Size(w - 18f, 4f), cornerRadius = CornerRadius(4f, 4f))
            }
            NavChrome.COMPACT_DOCK -> {
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 3f))
                drawRect(color = surface, topLeft = Offset(2f, 6f), size = Size(w - 4f, h - 12f))
                drawRoundRect(color = accent, topLeft = Offset(4f, h - 5f), size = Size(w - 8f, 3f), cornerRadius = CornerRadius(2f, 2f))
            }
            NavChrome.BOTTOM_TERMINAL -> {
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 5f))
                drawRect(color = surface, topLeft = Offset(2f, 9f), size = Size(w - 4f, h - 18f))
                drawRect(color = accent, topLeft = Offset(2f, h - 7f), size = Size(w - 4f, 5f))
            }
            NavChrome.LCARS_SPLIT_FRAME -> {
                drawRoundRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(4f, 4f))
                drawRoundRect(color = accent, topLeft = Offset(2f, 2f), size = Size(11f, h * 0.48f), cornerRadius = CornerRadius(4f, 4f))
                drawRoundRect(color = cs.tertiary, topLeft = Offset(2f, h * 0.56f), size = Size(11f, h * 0.40f), cornerRadius = CornerRadius(4f, 4f))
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
        modifier = Modifier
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
            modifier = Modifier
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("palette_${palette.key}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier = Modifier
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
