package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome

/**
 * Computes a WCAG 2.2 AA (>= 4.5:1) foreground color on top of an active [accent] fill
 * (shared by [ThemedHudChip] and [ThemedToolPanel] sweep headers), preferring the matched
 * semantic on-colour for both Material [ColorScheme] and [LinkpointColors] accent slots.
 */
internal fun activeAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): Color {
    val preferred = when {
        accent == colorScheme.primary -> colorScheme.onPrimary
        accent == colorScheme.secondary -> colorScheme.onSecondary
        accent == colorScheme.tertiary -> colorScheme.onTertiary
        accent == colorScheme.error -> colorScheme.onError
        extra != null && accent == extra.ok -> extra.onOk
        extra != null && accent == extra.warn -> extra.onWarn
        extra != null && accent == extra.info -> extra.onInfo
        extra != null && accent == extra.badge -> extra.onBadge
        else -> colorScheme.onPrimary
    }
    return ColorContrast.bestOnColor(
        container = accent,
        preferred = preferred,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
}

/**
 * Computes the header title/icon foreground and effective header container background for
 * [ThemedToolPanel] across all 8 [NavChrome] styles.
 */
internal fun panelHeaderColors(
    navChrome: NavChrome,
    accentColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): Pair<Color, Color> = when (navChrome) {
    NavChrome.LCARS_SPLIT_FRAME, NavChrome.WIN95_CLASSIC -> {
        val bg = accentColor.copy(alpha = 1f)
        activeAccentForeground(bg, colorScheme, extra) to bg
    }
    NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> {
        val bg = ColorContrast.blend(colorScheme.background, accentColor, 0.14f)
        val fg = ColorContrast.ensureMinContrast(accentColor, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.WINAMP_CLASSIC -> {
        val bg = ColorContrast.blend(colorScheme.surfaceContainerHighest, accentColor, 0.12f)
        val fg = ColorContrast.ensureMinContrast(accentColor, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.STARGATE_COMMAND -> {
        val bg = ColorContrast.blend(colorScheme.surfaceContainerLow, accentColor, 0.14f)
        val fg = ColorContrast.ensureMinContrast(accentColor, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.ORBITAL_HUD, NavChrome.LIQUID_GLASS, NavChrome.FRUTIGER_AERO -> {
        val bg = ColorContrast.blend(colorScheme.surfaceContainerHigh, accentColor, 0.10f)
        val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.M3_EXPRESSIVE, NavChrome.MAC_AQUA -> {
        val bg = colorScheme.surfaceContainerHigh
        val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.PSP_XMB -> {
        val bg = colorScheme.surfaceContainerLow
        val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.TOP_PIVOT -> {
        val bg = colorScheme.surface
        val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.BOTTOM_DOCK -> {
        val bg = colorScheme.surfaceContainerHigh
        val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
    NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL, NavChrome.COMPACT_DOCK -> {
        val bg = colorScheme.surfaceContainer
        val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
        fg to bg
    }
}

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all Linkpoint Layout Packs (`LCARS`, `Metro`, `Terminal`, `Art Deco`,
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
    val (headerFg, _) = panelHeaderColors(pack.navChrome, accentColor, cs, lp)
    val closeContentDescription = "Close $title"

    val shape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
        NavChrome.LCARS_SPLIT_FRAME -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 10.dp,
            bottomStart = 24.dp,
            bottomEnd = 10.dp,
        )
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> RoundedCornerShape(2.dp)
        NavChrome.BOTTOM_EDITORIAL -> RoundedCornerShape(2.dp)
        NavChrome.LEFT_RAIL -> RoundedCornerShape(6.dp)
        NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(8.dp)
        NavChrome.ORBITAL_HUD, NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(pack.cornerLarge)
        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> RoundedCornerShape(14.dp)
        NavChrome.PSP_XMB -> RoundedCornerShape(10.dp)
        NavChrome.COMPACT_DOCK -> RoundedCornerShape(pack.cornerMedium)
        NavChrome.BOTTOM_DOCK -> RoundedCornerShape(pack.cornerLarge)
    }

    val containerColor = when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> Color.Black.copy(alpha = 0.94f)
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> cs.background.copy(alpha = 0.95f)
        NavChrome.STARGATE_COMMAND -> cs.surfaceContainerLow.copy(alpha = 0.95f)
        NavChrome.TOP_PIVOT -> cs.surface.copy(alpha = 0.97f)
        NavChrome.WINAMP_CLASSIC -> cs.surfaceContainer.copy(alpha = 0.96f)
        NavChrome.WIN95_CLASSIC -> cs.surfaceContainer.copy(alpha = 0.98f)
        NavChrome.FRUTIGER_AERO -> cs.surfaceContainerHigh.copy(alpha = 0.86f)
        NavChrome.PSP_XMB -> cs.surfaceContainerLow.copy(alpha = 0.82f)
        NavChrome.MAC_AQUA -> cs.surface.copy(alpha = 0.96f)
        NavChrome.ORBITAL_HUD -> cs.surfaceContainerHigh.copy(alpha = 0.89f)
        NavChrome.LIQUID_GLASS -> Color.Transparent
        NavChrome.M3_EXPRESSIVE -> cs.surfaceContainerHigh.copy(alpha = 0.96f)
        NavChrome.COMPACT_DOCK -> cs.surfaceContainer.copy(alpha = 0.94f)
        NavChrome.BOTTOM_DOCK -> cs.surfaceContainerHigh.copy(alpha = 0.92f)
        else -> cs.surfaceContainer.copy(alpha = 0.96f)
    }

    val border: BorderStroke? = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, accentColor.copy(alpha = 0.7f))
        NavChrome.PIP_BOY -> BorderStroke(1.5.dp, accentColor.copy(alpha = 0.85f))
        NavChrome.STARGATE_COMMAND -> BorderStroke(1.25.dp, accentColor.copy(alpha = 0.65f))
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, accentColor.copy(alpha = 0.48f))
        NavChrome.LIQUID_GLASS -> null
        NavChrome.FRUTIGER_AERO -> BorderStroke(1.dp, Color.White.copy(alpha = 0.42f))
        NavChrome.PSP_XMB -> BorderStroke(0.75.dp, cs.primary.copy(alpha = 0.36f))
        NavChrome.MAC_AQUA -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.75f))
        NavChrome.M3_EXPRESSIVE -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f))
        NavChrome.COMPACT_DOCK -> BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.65f))
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> BorderStroke(1.dp, cs.outlineVariant)
        NavChrome.BOTTOM_DOCK -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f))
        NavChrome.LCARS_SPLIT_FRAME, NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> null
    }

    val elevatedChrome = pack.navChrome == NavChrome.BOTTOM_DOCK ||
        pack.navChrome == NavChrome.ORBITAL_HUD ||
        pack.navChrome == NavChrome.FRUTIGER_AERO ||
        pack.navChrome == NavChrome.MAC_AQUA ||
        pack.navChrome == NavChrome.M3_EXPRESSIVE

    val surfaceModifier = when (pack.navChrome) {
        NavChrome.LIQUID_GLASS -> modifier.themedLiquidGlass(
            cornerRadius = pack.cornerLarge,
            alpha = 0.82f,
            refractionStrength = 0.95f,
        )
        NavChrome.PIP_BOY -> modifier.pipBoyCornerBrackets(color = accentColor)
        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> modifier.bevel3DFrame(raised = true, thickness = 2.dp)
        NavChrome.FRUTIGER_AERO -> modifier.frutigerAeroGloss(cornerRadius = 14.dp, tint = cs.surfaceContainerHigh)
        else -> modifier
    }

    Surface(
        modifier = surfaceModifier,
        shape = shape,
        color = containerColor,
        border = border,
        tonalElevation = if (elevatedChrome) 6.dp else 0.dp,
        shadowElevation = if (elevatedChrome) 8.dp else 0.dp,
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
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                            headerActions?.invoke()
                            if (onClose != null) {
                                IconButton(
                                    onClick = onClose,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = headerFg, modifier = Modifier.size(18.dp))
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

            NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (pack.navChrome == NavChrome.PIP_BOY) {
                        Box(Modifier.fillMaxWidth().height(2.dp).background(accentColor))
                    }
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
                            color = headerFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = headerFg, modifier = Modifier.size(18.dp))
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
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (!subtitle.isNullOrBlank()) {
                                val subColor = ColorContrast.ensureMinContrast(accentColor, cs.surface, ColorContrast.WCAG_AA_TEXT)
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = subColor,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = headerFg)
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
                // Art Deco: hairline left accent rule + uppercase tracked header
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(accentColor))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "◆ ${title.uppercase()}",
                                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.5.sp),
                                    color = headerFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.semantics { heading() },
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
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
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
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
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
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = headerFg)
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
                val orbitalHeaderBg = ColorContrast.blend(cs.surfaceContainerHigh, accentColor, 0.10f)
                val orbitalAccentFg = ColorContrast.ensureMinContrast(accentColor, orbitalHeaderBg, ColorContrast.WCAG_AA_TEXT)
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
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = orbitalAccentFg,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = orbitalAccentFg)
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
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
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
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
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

            NavChrome.STARGATE_COMMAND -> {
                // Stargate Command: angular chevron header band with glowing lock segments
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(accentColor.copy(alpha = 0.14f))
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .size(width = 14.dp, height = 6.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accentColor),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title.uppercase(),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    letterSpacing = 1.4.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = headerFg, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(thickness = 1.25.dp, color = accentColor.copy(alpha = 0.55f))
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content,
                    )
                }
            }

            NavChrome.WINAMP_CLASSIC -> {
                // Winamp Classic: grooved metallic mini titlebar + sunken dark chassis
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainerHighest)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.width(12.dp).height(4.dp).background(accentColor.copy(alpha = 0.7f)))
                        Text(
                            text = title.uppercase(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.2.sp,
                            ),
                            color = headerFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        headerActions?.invoke()
                        if (onClose != null) {
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable(role = Role.Button, onClick = onClose)
                                    .testTag("tool_panel_close"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .bevel3DFrame(raised = true, thickness = 1.5.dp)
                                        .background(cs.surfaceContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = cs.onSurface, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant)
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.secondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content,
                    )
                }
            }

            NavChrome.WIN95_CLASSIC -> {
                // Windows 95/98 Classic: vibrant titlebar + classic 3D raised square [×] button
                Column(modifier = Modifier.fillMaxWidth().padding(3.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(accentColor)
                            .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = headerFg.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable(role = Role.Button, onClick = onClose)
                                    .testTag("tool_panel_close"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .bevel3DFrame(raised = true, thickness = 1.5.dp)
                                        .background(cs.surfaceContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = cs.onSurface, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content,
                    )
                }
            }

            NavChrome.MAC_AQUA -> {
                // Mac OS Aqua: brushed pinstripe titlebar + left traffic light orbs
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .macAquaPinstripe()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MacAquaTrafficLights(onClose = onClose)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        headerActions?.invoke()
                        if (onClose != null) {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.65f))
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }

            NavChrome.FRUTIGER_AERO, NavChrome.PSP_XMB, NavChrome.BOTTOM_DOCK, NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE -> {
                // Polished / Liquid Glass / Frutiger Aero / PSP XMB / M3 Expressive
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (pack.navChrome == NavChrome.M3_EXPRESSIVE) {
                            Box(
                                Modifier
                                    .width(4.dp)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(accentColor),
                            )
                            Spacer(Modifier.width(10.dp))
                        } else if (pack.navChrome == NavChrome.PSP_XMB) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accentColor),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = if (pack.navChrome == NavChrome.M3_EXPRESSIVE) {
                                    MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                                } else {
                                    MaterialTheme.typography.titleMedium
                                },
                                color = headerFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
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
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).minimumInteractiveComponentSize().testTag("tool_panel_close"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = closeContentDescription, tint = cs.onSurfaceVariant)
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

/**
 * Computes the foreground and opaque reference background for [ThemedHudChip] in both
 * active and inactive states across all 8 [NavChrome] styles.
 */
internal fun hudChipColors(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): Pair<Color, Color> {
    if (active) {
        val bg = accent.copy(alpha = 1f)
        return activeAccentForeground(bg, colorScheme, extra) to bg
    }
    return when (navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> {
            val fg = ColorContrast.ensureMinContrast(accent, Color.Black, ColorContrast.WCAG_AA_TEXT)
            fg to Color.Black
        }
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> {
            val fg = ColorContrast.ensureMinContrast(accent, colorScheme.background, ColorContrast.WCAG_AA_TEXT)
            fg to colorScheme.background
        }
        NavChrome.STARGATE_COMMAND -> {
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
            fg to colorScheme.surfaceContainerLow
        }
        else -> {
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerHigh, ColorContrast.WCAG_AA_TEXT)
            fg to colorScheme.surfaceContainerHigh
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
    role: Role = Role.Button,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isActive = selected ?: active
    val shape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.ORBITAL_HUD,
        NavChrome.BOTTOM_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.M3_EXPRESSIVE,
        -> RoundedCornerShape(999.dp)
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> RoundedCornerShape(2.dp)
        NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(5.dp)
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> RoundedCornerShape(4.dp)
        NavChrome.PSP_XMB -> RoundedCornerShape(10.dp)
        NavChrome.COMPACT_DOCK -> RoundedCornerShape(8.dp)
    }
    val (fg, baseBg) = hudChipColors(
        active = isActive,
        accent = accent,
        navChrome = pack.navChrome,
        colorScheme = cs,
        extra = lp,
    )
    val bg = when {
        isActive -> baseBg
        pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> Color.Black.copy(alpha = 0.85f)
        pack.navChrome == NavChrome.BOTTOM_TERMINAL || pack.navChrome == NavChrome.PIP_BOY -> cs.background.copy(alpha = 0.88f)
        pack.navChrome == NavChrome.STARGATE_COMMAND -> cs.surfaceContainerLow.copy(alpha = 0.88f)
        pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC -> cs.surfaceContainer.copy(alpha = 0.94f)
        pack.navChrome == NavChrome.LIQUID_GLASS -> Color.Transparent
        pack.navChrome == NavChrome.FRUTIGER_AERO -> cs.surfaceContainerHigh.copy(alpha = 0.82f)
        pack.navChrome == NavChrome.PSP_XMB -> cs.surfaceContainerLow.copy(alpha = 0.78f)
        pack.navChrome == NavChrome.MAC_AQUA -> cs.surfaceContainerHigh.copy(alpha = 0.90f)
        pack.navChrome == NavChrome.ORBITAL_HUD -> cs.surfaceContainerHigh.copy(alpha = 0.82f)
        else -> cs.surfaceContainerHigh.copy(alpha = 0.86f)
    }
    val border = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.PIP_BOY -> BorderStroke(1.5.dp, if (isActive) accent else accent.copy(alpha = 0.55f))
        NavChrome.STARGATE_COMMAND -> BorderStroke(1.25.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.LIQUID_GLASS -> if (isActive) BorderStroke(1.dp, Color.White.copy(alpha = 0.42f)) else null
        NavChrome.FRUTIGER_AERO -> BorderStroke(1.dp, if (isActive) Color.White.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.35f))
        NavChrome.PSP_XMB -> BorderStroke(1.dp, if (isActive) accent else cs.outlineVariant.copy(alpha = 0.45f))
        NavChrome.MAC_AQUA -> BorderStroke(1.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.M3_EXPRESSIVE -> BorderStroke(1.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.LCARS_SPLIT_FRAME -> BorderStroke(1.5.dp, accent)
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> BorderStroke(1.dp, cs.outlineVariant)
        NavChrome.COMPACT_DOCK -> BorderStroke(0.75.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.BOTTOM_DOCK -> BorderStroke(1.dp, if (isActive) accent else cs.outlineVariant)
        NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> null
    }
    val displayLabel = when {
        pack.navChrome == NavChrome.PIP_BOY && isActive -> "> ${label.uppercase()}"
        pack.uppercaseHeaders -> label.uppercase()
        else -> label
    }
    val performHaptic = rememberHapticPerformer()
    val hapticClick = {
        if (enabled) {
            performHaptic(
                if (selected != null || role == Role.Tab) HapticEffect.SELECTION_TICK
                else HapticEffect.CHIP_TAP,
            )
            onClick()
        }
    }
    val interactionModifier = if (selected != null || role == Role.Tab) {
        Modifier.selectable(
            selected = isActive,
            enabled = enabled,
            onClick = hapticClick,
            role = role,
        )
    } else {
        Modifier.clickable(
            enabled = enabled,
            onClick = hapticClick,
            role = role,
        )
    }
    val effectiveFg = if (enabled) fg else cs.onSurface.copy(alpha = 0.38f)
    val skinSurfaceModifier = when {
        pack.navChrome == NavChrome.LIQUID_GLASS && !isActive -> Modifier.themedLiquidGlass(
            cornerRadius = 999.dp,
            alpha = 0.74f,
            refractionStrength = 0.8f,
        )
        pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC ->
            Modifier.bevel3DFrame(raised = !isActive, thickness = 1.5.dp)
        pack.navChrome == NavChrome.FRUTIGER_AERO && !isActive ->
            Modifier.frutigerAeroGloss(cornerRadius = 24.dp, tint = cs.surfaceContainerHigh)
        pack.navChrome == NavChrome.MAC_AQUA && isActive ->
            Modifier.macAquaGel(tint = accent, cornerRadius = 24.dp)
        else -> Modifier
    }

    Row(
        modifier = modifier
            .then(interactionModifier)
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = 36.dp)
            .then(skinSurfaceModifier)
            .clip(shape)
            .then(if (bg != Color.Transparent && !(pack.navChrome == NavChrome.MAC_AQUA && isActive)) Modifier.background(bg, shape) else Modifier)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (pack.navChrome == NavChrome.WINAMP_CLASSIC) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (isActive) fg else cs.outlineVariant.copy(alpha = 0.55f)),
            )
        }
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = effectiveFg, modifier = Modifier.size(16.dp))
        }
        Text(
            text = displayLabel,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (isActive || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) FontWeight.Bold else FontWeight.SemiBold,
                letterSpacing = if (pack.uppercaseHeaders) 0.9.sp else 0.sp,
            ),
            color = effectiveFg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { heading() },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (pack.navChrome) {
                NavChrome.LCARS_SPLIT_FRAME -> Box(
                    Modifier
                        .size(width = 18.dp, height = 8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(cs.secondary),
                )
                NavChrome.ORBITAL_HUD, NavChrome.PSP_XMB -> Box(
                    Modifier
                        .size(width = 8.dp, height = 8.dp)
                        .clip(CircleShape)
                        .background(cs.primary),
                )
                NavChrome.STARGATE_COMMAND -> Box(
                    Modifier
                        .size(width = 14.dp, height = 6.dp)
                        .clip(ChamferedCornerShape(2.dp))
                        .background(cs.primary),
                )
                NavChrome.LEFT_RAIL -> Text(
                    text = "◆",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> Text(
                    text = ">",
                    style = MaterialTheme.typography.labelLarge.copy(
                        letterSpacing = pack.headerLetterSpacing.sp,
                    ),
                    color = cs.primary,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                NavChrome.WINAMP_CLASSIC -> Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(cs.primary),
                )
                else -> Unit
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(
                    letterSpacing = pack.headerLetterSpacing.sp,
                ),
                color = when (pack.navChrome) {
                    NavChrome.LCARS_SPLIT_FRAME -> cs.secondary
                    else -> cs.primary
                },
            )
        }
        if (pack.navChrome == NavChrome.BOTTOM_EDITORIAL || pack.navChrome == NavChrome.WIN95_CLASSIC) {
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = cs.outlineVariant)
        }
    }
}
