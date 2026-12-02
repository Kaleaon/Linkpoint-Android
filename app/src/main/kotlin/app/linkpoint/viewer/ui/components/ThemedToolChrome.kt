package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome

/**
 * The foreground token the theme pairs with [accent] when it is one of the scheme's or
 * Linkpoint's accent slots (secondary / tertiary / error / ok / warn / info / badge).
 * Falls back to onPrimary for the primary slot and any custom accent colour.
 * Using the matched on-colour keeps panel titles and active HUD-chip labels legible for
 * every palette × layout combination (onPrimary alone drops below 2.4:1 on some accents).
 */
private fun ColorScheme.onColorFor(accent: Color, extra: LinkpointColors): Color = when (accent) {
    secondary -> onSecondary
    tertiary -> onTertiary
    error -> onError
    extra.ok -> extra.onOk
    extra.warn -> extra.onWarn
    extra.info -> extra.onInfo
    extra.badge -> extra.onBadge
    else -> onPrimary
}

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all Linkpoint Layout Packs (`LCARS`, `Metro`, `Terminal`, `Rule & Rail`,
 * `Press`, `Polished / Glass`, `Orbital HUD`, `Compact Dock`) and all Ktheme palettes without a single hardcoded color.
 */
@Composable
fun ThemedToolPanel(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onClose: (() -> Unit)? = null,
    headerActions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current

    val shape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT -> RectangleShape
        NavChrome.LCARS_SPLIT_FRAME -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 10.dp,
            bottomStart = 24.dp,
            bottomEnd = 10.dp,
        )
        NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(2.dp)
        NavChrome.BOTTOM_EDITORIAL -> RoundedCornerShape(2.dp)
        NavChrome.LEFT_RAIL -> RoundedCornerShape(6.dp)
        NavChrome.ORBITAL_HUD -> RoundedCornerShape(pack.cornerLarge)
        NavChrome.COMPACT_DOCK -> RoundedCornerShape(pack.cornerMedium)
        NavChrome.BOTTOM_DOCK -> RoundedCornerShape(pack.cornerLarge)
    }

    val containerColor = when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> Color.Black.copy(alpha = 0.94f)
        NavChrome.BOTTOM_TERMINAL -> cs.background.copy(alpha = 0.95f)
        NavChrome.TOP_PIVOT -> cs.surface.copy(alpha = 0.97f)
        NavChrome.ORBITAL_HUD -> cs.surfaceContainerHigh.copy(alpha = 0.89f)
        NavChrome.COMPACT_DOCK -> cs.surfaceContainer.copy(alpha = 0.94f)
        NavChrome.BOTTOM_DOCK -> cs.surfaceContainerHigh.copy(alpha = 0.92f)
        else -> cs.surfaceContainer.copy(alpha = 0.96f)
    }

    val border: BorderStroke? = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, accentColor.copy(alpha = 0.7f))
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, accentColor.copy(alpha = 0.48f))
        NavChrome.COMPACT_DOCK -> BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.65f))
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> BorderStroke(1.dp, cs.outlineVariant)
        NavChrome.BOTTOM_DOCK -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f))
        NavChrome.LCARS_SPLIT_FRAME, NavChrome.TOP_PIVOT -> null
    }

    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor,
        border = border,
        tonalElevation = if (pack.navChrome == NavChrome.BOTTOM_DOCK || pack.navChrome == NavChrome.ORBITAL_HUD) 6.dp else 0.dp,
        shadowElevation = if (pack.navChrome == NavChrome.BOTTOM_DOCK || pack.navChrome == NavChrome.ORBITAL_HUD) 8.dp else 0.dp,
    ) {
        when (pack.navChrome) {
            NavChrome.LCARS_SPLIT_FRAME -> {
                // Authentic LCARS elbow spine + top sweep bar
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Column(
                        modifier = Modifier
                            .width(14.dp)
                            .fillMaxHeight()
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1.4f)
                                .clip(RoundedCornerShape(topStart = 20.dp))
                                .background(accentColor),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(0.6f)
                                .background(cs.secondary),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(0.8f)
                                .clip(RoundedCornerShape(bottomStart = 20.dp))
                                .background(cs.tertiary),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        // Top LCARS sweep header bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(accentColor)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = title.uppercase(),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    letterSpacing = 1.6.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = cs.onColorFor(accentColor, lp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            headerActions?.invoke()
                            if (onClose != null) {
                                IconButton(
                                    onClick = onClose,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Close", tint = cs.onColorFor(accentColor, lp), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                                color = cs.secondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = content,
                        )
                    }
                }
            }

            NavChrome.BOTTOM_TERMINAL -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(accentColor.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "[ ${title.uppercase()} ]",
                            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.1.sp),
                            color = accentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = accentColor, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = accentColor.copy(alpha = 0.5f))
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = "// $subtitle",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content,
                    )
                }
            }

            NavChrome.TOP_PIVOT -> {
                // Metro: flat 0dp tile, bold accent top strip, oversized light title
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().height(4.dp).background(accentColor))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title.lowercase(),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Light),
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accentColor,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = cs.onSurface)
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }

            NavChrome.LEFT_RAIL -> {
                // Rule & Rail: hairline left accent rule + uppercase tracked header
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(accentColor))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title.uppercase(),
                                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.4.sp),
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                            headerActions?.invoke()
                            if (onClose != null) {
                                IconButton(
                                    onClick = onClose,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Close", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        HorizontalDivider(color = cs.outlineVariant)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            content = content,
                        )
                    }
                }
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                // Press: serif masthead + double hairline rule
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = cs.onSurface, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(thickness = 1.5.dp, color = cs.onSurface.copy(alpha = 0.7f))
                    Spacer(Modifier.height(2.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }

            NavChrome.ORBITAL_HUD -> {
                // Orbital HUD: translucent spatial canopy with glowing orbital badge + tracked uppercase title
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(accentColor.copy(alpha = 0.10f))
                            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .size(width = 10.dp, height = 10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(accentColor),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title.uppercase(),
                                style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 1.1.sp),
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accentColor,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = accentColor, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = accentColor.copy(alpha = 0.35f))
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }

            NavChrome.COMPACT_DOCK -> {
                // Compact Dock: tight spatial header & padding for maximum canvas visibility
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content,
                    )
                }
            }

            NavChrome.BOTTOM_DOCK -> {
                // Polished / Glass: rounded elevated card with crisp header
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

/** Theme-adapted compact action pill/tile for the 3D HUD cockpit and toolbars. */
@Composable
fun ThemedHudChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val shape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT -> RectangleShape
        NavChrome.LCARS_SPLIT_FRAME, NavChrome.ORBITAL_HUD, NavChrome.BOTTOM_DOCK -> RoundedCornerShape(999.dp)
        NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(2.dp)
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> RoundedCornerShape(4.dp)
        NavChrome.COMPACT_DOCK -> RoundedCornerShape(8.dp)
    }
    val bg = when {
        active && pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> accent
        active -> accent.copy(alpha = 0.90f)
        pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> Color.Black.copy(alpha = 0.85f)
        pack.navChrome == NavChrome.BOTTOM_TERMINAL -> cs.background.copy(alpha = 0.88f)
        pack.navChrome == NavChrome.ORBITAL_HUD -> cs.surfaceContainerHigh.copy(alpha = 0.82f)
        else -> cs.surfaceContainerHigh.copy(alpha = 0.86f)
    }
    val fg = when {
        active -> cs.onColorFor(accent, lp)
        pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> accent
        pack.navChrome == NavChrome.BOTTOM_TERMINAL -> accent
        pack.navChrome == NavChrome.ORBITAL_HUD -> cs.onSurface
        else -> cs.onSurface
    }
    val border = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, accent.copy(alpha = if (active) 1f else 0.6f))
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, accent.copy(alpha = if (active) 1f else 0.45f))
        NavChrome.LCARS_SPLIT_FRAME -> BorderStroke(1.5.dp, accent)
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> BorderStroke(1.dp, cs.outlineVariant)
        NavChrome.COMPACT_DOCK -> BorderStroke(0.75.dp, if (active) accent else cs.outlineVariant.copy(alpha = 0.6f))
        NavChrome.BOTTOM_DOCK -> BorderStroke(1.dp, if (active) accent else cs.outlineVariant.copy(alpha = 0.5f))
        NavChrome.TOP_PIVOT -> null
    }
    val displayLabel = if (pack.uppercaseHeaders) label.uppercase() else label

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = bg,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            }
            Text(
                text = displayLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (active || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) FontWeight.Bold else FontWeight.SemiBold,
                    letterSpacing = if (pack.uppercaseHeaders) 0.9.sp else 0.sp,
                ),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Theme-adapted section divider label inside tool panels and settings screens. */
@Composable
fun ThemedSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val text = if (pack.uppercaseHeaders) title.uppercase() else title
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
                Box(
                    Modifier
                        .size(width = 18.dp, height = 8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(cs.secondary),
                )
            } else if (pack.navChrome == NavChrome.ORBITAL_HUD) {
                Box(
                    Modifier
                        .size(width = 10.dp, height = 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(cs.primary),
                )
            } else if (pack.navChrome == NavChrome.LEFT_RAIL) {
                Box(Modifier.size(width = 3.dp, height = 14.dp).background(cs.primary))
            }
            Text(
                text = if (pack.navChrome == NavChrome.BOTTOM_TERMINAL) "> $text" else text,
                style = MaterialTheme.typography.labelLarge.copy(
                    letterSpacing = pack.headerLetterSpacing.sp,
                ),
                color = when (pack.navChrome) {
                    NavChrome.LCARS_SPLIT_FRAME -> cs.secondary
                    NavChrome.BOTTOM_TERMINAL -> cs.primary
                    else -> cs.primary
                },
            )
        }
        if (pack.navChrome == NavChrome.BOTTOM_EDITORIAL) {
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = cs.outlineVariant)
        }
    }
}
