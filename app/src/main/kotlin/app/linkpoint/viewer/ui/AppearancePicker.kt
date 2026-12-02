package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.*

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
                        text = if (LocalLinkpointLayout.current.uppercaseHeaders) "THEME & LAYOUT" else "Theme & Layout",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "${LayoutPacks.byKey(layoutKey).name} · ${Palettes.byKey(paletteKey).name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("appearance_sheet_close"),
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
 * Shared LazyColumn sections for Layout Packs and Colour Packs (filterable by family).
 * Used by both [AppearanceBottomSheet] and [SettingsScreen].
 */
fun LazyListScope.appearanceSettingsItems(
    currentLayoutKey: String,
    currentPaletteKey: String,
    selectedFamily: PaletteFamily,
    onSelectFamily: (PaletteFamily) -> Unit,
    onSelectLayout: (String) -> Unit,
    onSelectPalette: (String) -> Unit,
) {
    item(key = "header_layout_pack") {
        val layout = LocalLinkpointLayout.current
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = if (layout.uppercaseHeaders) "LAYOUT PACK" else "Layout pack",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Structural geometry and navigation chrome — pairs independently with any colour pack.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    item(key = "grid_layout_packs") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

    item(key = "divider_layout_palette") {
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }

    item(key = "header_colour_pack") {
        val layout = LocalLinkpointLayout.current
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (layout.uppercaseHeaders) "COLOUR PACK" else "Colour pack",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (fam in PaletteFamily.entries) {
                    FilterChip(
                        selected = selectedFamily == fam,
                        onClick = { onSelectFamily(fam) },
                        label = { Text(fam.label) },
                        modifier = Modifier.testTag("palette_family_${fam.name.lowercase()}"),
                    )
                }
            }
        }
    }

    val filtered = if (selectedFamily == PaletteFamily.ALL) {
        Palettes.ALL
    } else {
        Palettes.ALL.filter { it.family() == selectedFamily }
    }

    items(filtered, key = { "palette_${it.key}" }) { p ->
        PaletteRow(
            palette = p,
            selected = currentPaletteKey == p.key,
            onClick = { onSelectPalette(p.key) },
        )
    }
}

@Composable
private fun LayoutPackTile(
    pack: LayoutPack,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val borderColor = if (selected) cs.primary else cs.outlineVariant
    val containerColor = if (selected) cs.primaryContainer.copy(alpha = 0.35f) else cs.surfaceContainerLow

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("layout_pack_${pack.key}"),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = cs.onSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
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
                        shape = MaterialTheme.shapes.small,
                        color = cs.primary,
                        contentColor = cs.onPrimary,
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "Selected layout",
                            modifier = Modifier
                                .padding(3.dp)
                                .size(14.dp),
                        )
                    }
                }
            }
            Text(
                text = pack.name,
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
                // LCARS elbow + left spine blocks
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
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val borderColor = if (selected) cs.primary else cs.outlineVariant
    val bgColor = if (selected) cs.primaryContainer.copy(alpha = 0.30f) else cs.surfaceContainerLow

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .testTag("palette_${palette.key}"),
        shape = MaterialTheme.shapes.small,
        color = bgColor,
        contentColor = cs.onSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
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
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = palette.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = if (palette.light) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                        contentDescription = if (palette.light) "Light palette" else "Dark palette",
                        modifier = Modifier.size(13.dp),
                        tint = cs.onSurfaceVariant,
                    )
                }
                Text(
                    text = palette.note,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
