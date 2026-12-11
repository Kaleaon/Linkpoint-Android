package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Typography
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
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

internal enum class PanelSpineStyle { NONE, LCARS_ELBOW, ART_DECO_RULE }

internal enum class PanelLeadingBadge {
    NONE,
    ORBITAL_DOT,
    STARGATE_CHEVRON,
    WINAMP_BAR,
    MAC_AQUA_TRAFFIC_LIGHTS,
    M3_PILL,
    PSP_DOT,
}

internal enum class PanelDividerStyle { NONE, SINGLE, DOUBLE_EDITORIAL }

internal enum class PanelSubtitlePlacement { IN_HEADER, BELOW_HEADER }

internal enum class PanelCloseStyle { ICON_BUTTON, BEVELED_SQUARE }

/**
 * Resolved per-[NavChrome] visual tokens for [ThemedToolPanel], mirroring the
 * single-skeleton token pattern of [ThemedHudChip] across all 17 layout packs.
 */
internal data class PanelChromeStyle(
    val shape: Shape,
    val containerColor: Color,
    val border: BorderStroke?,
    val elevatedChrome: Boolean,
    val outerPadding: Dp = 0.dp,
    val topStripHeight: Dp = 0.dp,
    val spine: PanelSpineStyle = PanelSpineStyle.NONE,
    val leadingBadge: PanelLeadingBadge = PanelLeadingBadge.NONE,
    val headerBackground: Color = Color.Transparent,
    val useMacAquaPinstripeHeader: Boolean = false,
    val headerPadding: PaddingValues,
    val headerSpacing: Dp = 0.dp,
    val titleStyle: TextStyle,
    val titleColor: Color,
    val formatTitle: (String) -> String = { it },
    val subtitlePlacement: PanelSubtitlePlacement = PanelSubtitlePlacement.IN_HEADER,
    val subtitleStyle: TextStyle,
    val subtitleColor: Color,
    val formatSubtitle: (String) -> String = { it },
    val subtitleSingleLine: Boolean = false,
    val subtitleBelowPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    val divider: PanelDividerStyle = PanelDividerStyle.SINGLE,
    val dividerThickness: Dp = 1.dp,
    val dividerColor: Color = Color.Transparent,
    val closeStyle: PanelCloseStyle = PanelCloseStyle.ICON_BUTTON,
    val closeIconTint: Color,
    val closeIconSize: Dp? = null,
    val bodyPadding: PaddingValues,
    val bodySpacing: Dp,
)

internal fun panelChromeStyle(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    typography: Typography,
    extra: LinkpointColors? = null,
): PanelChromeStyle {
    val (headerFg, _) = panelHeaderColors(pack.navChrome, accentColor, colorScheme, extra)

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
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> colorScheme.background.copy(alpha = 0.95f)
        NavChrome.STARGATE_COMMAND -> colorScheme.surfaceContainerLow.copy(alpha = 0.95f)
        NavChrome.TOP_PIVOT -> colorScheme.surface.copy(alpha = 0.97f)
        NavChrome.WINAMP_CLASSIC -> colorScheme.surfaceContainer.copy(alpha = 0.96f)
        NavChrome.WIN95_CLASSIC -> colorScheme.surfaceContainer.copy(alpha = 0.98f)
        NavChrome.FRUTIGER_AERO -> colorScheme.surfaceContainerHigh.copy(alpha = 0.86f)
        NavChrome.PSP_XMB -> colorScheme.surfaceContainerLow.copy(alpha = 0.82f)
        NavChrome.MAC_AQUA -> colorScheme.surface.copy(alpha = 0.96f)
        NavChrome.ORBITAL_HUD -> colorScheme.surfaceContainerHigh.copy(alpha = 0.89f)
        NavChrome.LIQUID_GLASS -> Color.Transparent
        NavChrome.M3_EXPRESSIVE -> colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
        NavChrome.COMPACT_DOCK -> colorScheme.surfaceContainer.copy(alpha = 0.94f)
        NavChrome.BOTTOM_DOCK -> colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> colorScheme.surfaceContainer.copy(alpha = 0.96f)
    }

    val border: BorderStroke? = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, accentColor.copy(alpha = 0.7f))
        NavChrome.PIP_BOY -> BorderStroke(1.5.dp, accentColor.copy(alpha = 0.85f))
        NavChrome.STARGATE_COMMAND -> BorderStroke(1.25.dp, accentColor.copy(alpha = 0.65f))
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, accentColor.copy(alpha = 0.48f))
        NavChrome.LIQUID_GLASS -> BorderStroke(1.dp, colorScheme.outlineVariant)
        NavChrome.FRUTIGER_AERO -> BorderStroke(1.dp, Color.White.copy(alpha = 0.42f))
        NavChrome.PSP_XMB -> BorderStroke(0.75.dp, colorScheme.primary.copy(alpha = 0.36f))
        NavChrome.MAC_AQUA -> BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.75f))
        NavChrome.M3_EXPRESSIVE -> BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.5f))
        NavChrome.COMPACT_DOCK -> BorderStroke(0.75.dp, colorScheme.outlineVariant.copy(alpha = 0.65f))
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> BorderStroke(1.dp, colorScheme.outlineVariant)
        NavChrome.BOTTOM_DOCK -> BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.55f))
        NavChrome.LCARS_SPLIT_FRAME, NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> null
    }

    val elevatedChrome = pack.navChrome == NavChrome.BOTTOM_DOCK ||
        pack.navChrome == NavChrome.ORBITAL_HUD ||
        pack.navChrome == NavChrome.FRUTIGER_AERO ||
        pack.navChrome == NavChrome.MAC_AQUA ||
        pack.navChrome == NavChrome.M3_EXPRESSIVE

    return when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            spine = PanelSpineStyle.LCARS_ELBOW,
            headerBackground = accentColor,
            headerPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            titleStyle = typography.labelLarge.copy(letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold),
            titleColor = headerFg,
            formatTitle = { it.uppercase() },
            subtitlePlacement = PanelSubtitlePlacement.BELOW_HEADER,
            subtitleStyle = typography.labelSmall.copy(letterSpacing = 1.2.sp),
            subtitleColor = colorScheme.secondary,
            formatSubtitle = { it.uppercase() },
            subtitleBelowPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            divider = PanelDividerStyle.NONE,
            closeIconTint = headerFg,
            closeIconSize = 18.dp,
            bodyPadding = PaddingValues(12.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            topStripHeight = if (pack.navChrome == NavChrome.PIP_BOY) 2.dp else 0.dp,
            headerBackground = accentColor.copy(alpha = 0.14f),
            headerPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            titleStyle = typography.labelLarge.copy(letterSpacing = 1.1.sp),
            titleColor = headerFg,
            formatTitle = { "[ ${it.uppercase()} ]" },
            subtitlePlacement = PanelSubtitlePlacement.BELOW_HEADER,
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            formatSubtitle = { "// $it" },
            subtitleBelowPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            divider = PanelDividerStyle.SINGLE,
            dividerColor = accentColor.copy(alpha = 0.5f),
            closeIconTint = headerFg,
            closeIconSize = 18.dp,
            bodyPadding = PaddingValues(10.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.TOP_PIVOT -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            topStripHeight = 4.dp,
            headerPadding = PaddingValues(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 4.dp),
            titleStyle = typography.headlineSmall.copy(fontWeight = FontWeight.Light),
            titleColor = headerFg,
            formatTitle = { it.lowercase() },
            subtitleStyle = typography.labelSmall,
            subtitleColor = ColorContrast.ensureMinContrast(accentColor, colorScheme.surface, ColorContrast.WCAG_AA_TEXT),
            divider = PanelDividerStyle.NONE,
            closeIconTint = headerFg,
            closeIconSize = null,
            bodyPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            bodySpacing = 10.dp,
        )

        NavChrome.LEFT_RAIL -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            spine = PanelSpineStyle.ART_DECO_RULE,
            headerPadding = PaddingValues(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
            titleStyle = typography.labelLarge.copy(letterSpacing = 1.5.sp),
            titleColor = headerFg,
            formatTitle = { "◆ ${it.uppercase()}" },
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            divider = PanelDividerStyle.SINGLE,
            dividerColor = colorScheme.outlineVariant,
            closeIconTint = colorScheme.onSurfaceVariant,
            closeIconSize = 18.dp,
            bodyPadding = PaddingValues(12.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.BOTTOM_EDITORIAL -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            headerPadding = PaddingValues(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
            titleStyle = typography.titleLarge,
            titleColor = headerFg,
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            divider = PanelDividerStyle.DOUBLE_EDITORIAL,
            closeIconTint = headerFg,
            closeIconSize = null,
            bodyPadding = PaddingValues(14.dp),
            bodySpacing = 10.dp,
        )

        NavChrome.ORBITAL_HUD -> {
            val orbitalHeaderBg = ColorContrast.blend(colorScheme.surfaceContainerHigh, accentColor, 0.10f)
            val orbitalAccentFg = ColorContrast.ensureMinContrast(accentColor, orbitalHeaderBg, ColorContrast.WCAG_AA_TEXT)
            PanelChromeStyle(
                shape = shape,
                containerColor = containerColor,
                border = border,
                elevatedChrome = elevatedChrome,
                leadingBadge = PanelLeadingBadge.ORBITAL_DOT,
                headerBackground = accentColor.copy(alpha = 0.10f),
                headerPadding = PaddingValues(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                headerSpacing = 8.dp,
                titleStyle = typography.titleSmall.copy(letterSpacing = 1.1.sp),
                titleColor = headerFg,
                formatTitle = { it.uppercase() },
                subtitleStyle = typography.labelSmall,
                subtitleColor = orbitalAccentFg,
                divider = PanelDividerStyle.SINGLE,
                dividerColor = accentColor.copy(alpha = 0.35f),
                closeIconTint = orbitalAccentFg,
                closeIconSize = null,
                bodyPadding = PaddingValues(14.dp),
                bodySpacing = 10.dp,
            )
        }

        NavChrome.COMPACT_DOCK -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            headerPadding = PaddingValues(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
            titleStyle = typography.titleSmall,
            titleColor = headerFg,
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            divider = PanelDividerStyle.SINGLE,
            dividerColor = colorScheme.outlineVariant.copy(alpha = 0.45f),
            closeIconTint = colorScheme.onSurfaceVariant,
            closeIconSize = 18.dp,
            bodyPadding = PaddingValues(10.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.STARGATE_COMMAND -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            leadingBadge = PanelLeadingBadge.STARGATE_CHEVRON,
            headerBackground = accentColor.copy(alpha = 0.14f),
            headerPadding = PaddingValues(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
            headerSpacing = 8.dp,
            titleStyle = typography.labelLarge.copy(letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold),
            titleColor = headerFg,
            formatTitle = { it.uppercase() },
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            formatSubtitle = { it.uppercase() },
            divider = PanelDividerStyle.SINGLE,
            dividerThickness = 1.25.dp,
            dividerColor = accentColor.copy(alpha = 0.55f),
            closeIconTint = headerFg,
            closeIconSize = 18.dp,
            bodyPadding = PaddingValues(12.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.WINAMP_CLASSIC -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            leadingBadge = PanelLeadingBadge.WINAMP_BAR,
            headerBackground = colorScheme.surfaceContainerHighest,
            headerPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            headerSpacing = 6.dp,
            titleStyle = typography.labelMedium.copy(fontWeight = FontWeight.Black, letterSpacing = 1.2.sp),
            titleColor = headerFg,
            formatTitle = { it.uppercase() },
            subtitlePlacement = PanelSubtitlePlacement.BELOW_HEADER,
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.secondary,
            formatSubtitle = { it.uppercase() },
            subtitleBelowPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
            divider = PanelDividerStyle.SINGLE,
            dividerColor = colorScheme.outlineVariant,
            closeStyle = PanelCloseStyle.BEVELED_SQUARE,
            closeIconTint = colorScheme.onSurface,
            closeIconSize = 13.dp,
            bodyPadding = PaddingValues(10.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.WIN95_CLASSIC -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            outerPadding = 3.dp,
            headerBackground = accentColor,
            headerPadding = PaddingValues(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            headerSpacing = 6.dp,
            titleStyle = typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            titleColor = headerFg,
            subtitleStyle = typography.labelSmall,
            subtitleColor = headerFg.copy(alpha = 0.85f),
            subtitleSingleLine = true,
            divider = PanelDividerStyle.NONE,
            closeStyle = PanelCloseStyle.BEVELED_SQUARE,
            closeIconTint = colorScheme.onSurface,
            closeIconSize = 13.dp,
            bodyPadding = PaddingValues(10.dp),
            bodySpacing = 8.dp,
        )

        NavChrome.MAC_AQUA -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            leadingBadge = PanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS,
            useMacAquaPinstripeHeader = true,
            headerPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            headerSpacing = 10.dp,
            titleStyle = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            titleColor = headerFg,
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            subtitleSingleLine = true,
            divider = PanelDividerStyle.SINGLE,
            dividerColor = colorScheme.outlineVariant.copy(alpha = 0.65f),
            closeIconTint = colorScheme.onSurfaceVariant,
            closeIconSize = 18.dp,
            bodyPadding = PaddingValues(12.dp),
            bodySpacing = 10.dp,
        )

        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.BOTTOM_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        -> PanelChromeStyle(
            shape = shape,
            containerColor = containerColor,
            border = border,
            elevatedChrome = elevatedChrome,
            leadingBadge = when (pack.navChrome) {
                NavChrome.M3_EXPRESSIVE -> PanelLeadingBadge.M3_PILL
                NavChrome.PSP_XMB -> PanelLeadingBadge.PSP_DOT
                else -> PanelLeadingBadge.NONE
            },
            headerPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            titleStyle = if (pack.navChrome == NavChrome.M3_EXPRESSIVE) {
                typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            } else {
                typography.titleMedium
            },
            titleColor = headerFg,
            subtitleStyle = typography.labelSmall,
            subtitleColor = colorScheme.onSurfaceVariant,
            divider = PanelDividerStyle.SINGLE,
            dividerColor = colorScheme.outlineVariant.copy(alpha = 0.45f),
            closeIconTint = colorScheme.onSurfaceVariant,
            closeIconSize = null,
            bodyPadding = PaddingValues(14.dp),
            bodySpacing = 10.dp,
        )
    }
}

@Composable
private fun ToolPanelCloseButton(
    onClose: () -> Unit,
    contentDescription: String,
    closeStyle: PanelCloseStyle,
    tint: Color,
    iconSize: Dp?,
) {
    val cs = MaterialTheme.colorScheme
    when (closeStyle) {
        PanelCloseStyle.ICON_BUTTON -> IconButton(
            onClick = onClose,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .minimumInteractiveComponentSize()
                .testTag("tool_panel_close"),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = contentDescription,
                tint = tint,
                modifier = if (iconSize != null) Modifier.size(iconSize) else Modifier,
            )
        }

        PanelCloseStyle.BEVELED_SQUARE -> Box(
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
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(iconSize ?: 13.dp),
                )
            }
        }
    }
}

@Composable
private fun PanelSpineDecoration(
    spine: PanelSpineStyle,
    accentColor: Color,
) {
    val cs = MaterialTheme.colorScheme
    when (spine) {
        PanelSpineStyle.NONE -> Unit
        PanelSpineStyle.LCARS_ELBOW -> Column(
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

        PanelSpineStyle.ART_DECO_RULE -> Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accentColor),
        )
    }
}

@Composable
private fun PanelLeadingDecoration(
    badge: PanelLeadingBadge,
    accentColor: Color,
    onClose: (() -> Unit)?,
) {
    when (badge) {
        PanelLeadingBadge.NONE -> Unit
        PanelLeadingBadge.ORBITAL_DOT -> Box(
            Modifier
                .size(width = 10.dp, height = 10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(accentColor),
        )
        PanelLeadingBadge.STARGATE_CHEVRON -> Box(
            Modifier
                .size(width = 14.dp, height = 6.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accentColor),
        )
        PanelLeadingBadge.WINAMP_BAR -> Box(
            Modifier
                .width(12.dp)
                .height(4.dp)
                .background(accentColor.copy(alpha = 0.7f)),
        )
        PanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS -> MacAquaTrafficLights(onClose = onClose)
        PanelLeadingBadge.M3_PILL -> {
            Box(
                Modifier
                    .width(4.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(accentColor),
            )
            Spacer(Modifier.width(10.dp))
        }
        PanelLeadingBadge.PSP_DOT -> {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun PanelDividerRule(style: PanelChromeStyle) {
    val cs = MaterialTheme.colorScheme
    when (style.divider) {
        PanelDividerStyle.NONE -> Unit
        PanelDividerStyle.SINGLE -> HorizontalDivider(
            thickness = style.dividerThickness,
            color = style.dividerColor,
        )
        PanelDividerStyle.DOUBLE_EDITORIAL -> {
            HorizontalDivider(thickness = 1.5.dp, color = cs.onSurface.copy(alpha = 0.7f))
            Spacer(Modifier.height(2.dp))
            HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant)
        }
    }
}

/**
 * Computes WCAG 2.2 AA (>= 4.5:1) content foreground and opaque reference background for
 * [ThemedHudSurface] across all 17 [LayoutPack] styles, supporting both default pack surfaces
 * and semantic container overrides (e.g. warning/error strips).
 */
internal fun hudSurfaceColors(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    typography: Typography,
    extra: LinkpointColors? = null,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
): Pair<Color, Color> {
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = colorScheme,
        typography = typography,
        extra = extra,
    )
    val refBg = when {
        containerColorOverride != null -> containerColorOverride.copy(alpha = 1f)
        pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> Color.Black
        pack.navChrome == NavChrome.BOTTOM_TERMINAL || pack.navChrome == NavChrome.PIP_BOY -> colorScheme.background
        pack.navChrome == NavChrome.LIQUID_GLASS -> colorScheme.surfaceContainerHigh
        else -> style.containerColor.copy(alpha = 1f)
    }
    val preferredFg = contentColorOverride ?: colorScheme.onSurface
    val fg = ColorContrast.bestOnColor(
        container = refBg,
        preferred = preferredFg,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    return fg to refBg
}

/**
 * Compact theme-adapted HUD surface container for lightweight cards, telemetry strips, and
 * persistent viewport overlays that reuse [panelChromeStyle] tokens (shape, container color,
 * border, elevation, and pack decorators) without a full [ThemedToolPanel] header bar.
 */
@Composable
fun ThemedHudSurface(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    borderOverride: BorderStroke? = null,
    showTopStrip: Boolean = false,
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
    )
    val (contentColor, _) = hudSurfaceColors(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        containerColorOverride = containerColorOverride,
        contentColorOverride = contentColorOverride,
    )
    val effectiveContainerColor = containerColorOverride ?: style.containerColor
    val effectiveBorder = borderOverride ?: style.border
    val surfaceModifier = when (pack.navChrome) {
        NavChrome.LIQUID_GLASS -> if (containerColorOverride == null) {
            modifier.themedLiquidGlass(
                cornerRadius = pack.cornerLarge,
                alpha = 0.82f,
                refractionStrength = 0.95f,
            )
        } else {
            modifier
        }
        NavChrome.PIP_BOY -> modifier.pipBoyCornerBrackets(color = accentColor)
        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> modifier.bevel3DFrame(raised = true, thickness = 2.dp)
        NavChrome.FRUTIGER_AERO -> modifier.frutigerAeroGloss(
            cornerRadius = 14.dp,
            tint = containerColorOverride ?: cs.surfaceContainerHigh,
        )
        else -> modifier
    }

    Surface(
        modifier = surfaceModifier,
        shape = style.shape,
        color = effectiveContainerColor,
        contentColor = contentColor,
        border = effectiveBorder,
        tonalElevation = if (style.elevatedChrome) 6.dp else 0.dp,
        shadowElevation = if (style.elevatedChrome) 8.dp else 0.dp,
    ) {
        if (showTopStrip && style.topStripHeight > 0.dp) {
            Column {
                Box(Modifier.fillMaxWidth().height(style.topStripHeight).background(accentColor))
                content()
            }
        } else {
            content()
        }
    }
}

/**
 * Shared theme-aware tool chrome so every floating panel, drawer, sheet, pill, and HUD widget
 * adapts natively to all 17 Linkpoint Layout Packs and all Ktheme palettes without a single hardcoded color.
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
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
    )
    val closeContentDescription = "Close $title"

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

    val panelColumn: @Composable (Modifier) -> Unit = { colModifier ->
        Column(
            modifier = colModifier.then(
                if (style.outerPadding > 0.dp) Modifier.padding(style.outerPadding) else Modifier,
            ),
        ) {
            if (style.topStripHeight > 0.dp) {
                Box(Modifier.fillMaxWidth().height(style.topStripHeight).background(accentColor))
            }
            val headerBgModifier = when {
                style.useMacAquaPinstripeHeader -> Modifier.macAquaPinstripe()
                style.headerBackground != Color.Transparent -> Modifier.background(style.headerBackground)
                else -> Modifier
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(headerBgModifier)
                    .padding(style.headerPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (style.headerSpacing > 0.dp) {
                    Arrangement.spacedBy(style.headerSpacing)
                } else {
                    Arrangement.Start
                },
            ) {
                PanelLeadingDecoration(
                    badge = style.leadingBadge,
                    accentColor = accentColor,
                    onClose = onClose,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = style.formatTitle(title),
                        style = style.titleStyle,
                        color = style.titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (!subtitle.isNullOrBlank() && style.subtitlePlacement == PanelSubtitlePlacement.IN_HEADER) {
                        Text(
                            text = style.formatSubtitle(subtitle),
                            style = style.subtitleStyle,
                            color = style.subtitleColor,
                            maxLines = if (style.subtitleSingleLine) 1 else Int.MAX_VALUE,
                            overflow = if (style.subtitleSingleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                        )
                    }
                }
                headerActions?.invoke()
                if (onClose != null) {
                    ToolPanelCloseButton(
                        onClose = onClose,
                        contentDescription = closeContentDescription,
                        closeStyle = style.closeStyle,
                        tint = style.closeIconTint,
                        iconSize = style.closeIconSize,
                    )
                }
            }
            PanelDividerRule(style)
            if (!subtitle.isNullOrBlank() && style.subtitlePlacement == PanelSubtitlePlacement.BELOW_HEADER) {
                Text(
                    text = style.formatSubtitle(subtitle),
                    style = style.subtitleStyle,
                    color = style.subtitleColor,
                    modifier = Modifier.padding(style.subtitleBelowPadding),
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(style.bodyPadding),
                verticalArrangement = Arrangement.spacedBy(style.bodySpacing),
                content = content,
            )
        }
    }

    Surface(
        modifier = surfaceModifier,
        shape = style.shape,
        color = style.containerColor,
        border = style.border,
        tonalElevation = if (style.elevatedChrome) 6.dp else 0.dp,
        shadowElevation = if (style.elevatedChrome) 8.dp else 0.dp,
    ) {
        if (style.spine != PanelSpineStyle.NONE) {
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                PanelSpineDecoration(spine = style.spine, accentColor = accentColor)
                panelColumn(Modifier.weight(1f))
            }
        } else {
            panelColumn(Modifier.fillMaxWidth())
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

/**
 * Computes the WCAG 2.2 SC 1.4.11 (>= 3.0:1) border color for [ThemedHudChip] across all
 * 17 [NavChrome] styles, including [NavChrome.TOP_PIVOT] and [NavChrome.LIQUID_GLASS].
 */
internal fun hudChipBorderColor(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
): Color = when (navChrome) {
    NavChrome.LCARS_SPLIT_FRAME -> accent
    NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> colorScheme.outlineVariant
    else -> if (active) accent else colorScheme.outlineVariant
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
    val chipBorderColor = hudChipBorderColor(
        active = isActive,
        accent = accent,
        navChrome = pack.navChrome,
        colorScheme = cs,
    )
    val border = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.PIP_BOY -> BorderStroke(1.5.dp, chipBorderColor)
        NavChrome.STARGATE_COMMAND -> BorderStroke(1.25.dp, chipBorderColor)
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.LIQUID_GLASS -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.FRUTIGER_AERO -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.PSP_XMB -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.MAC_AQUA -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.M3_EXPRESSIVE -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.LCARS_SPLIT_FRAME -> BorderStroke(1.5.dp, chipBorderColor)
        NavChrome.LEFT_RAIL, NavChrome.BOTTOM_EDITORIAL -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.COMPACT_DOCK -> BorderStroke(0.75.dp, chipBorderColor)
        NavChrome.BOTTOM_DOCK -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.TOP_PIVOT -> BorderStroke(1.dp, chipBorderColor)
        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> null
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
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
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

/** A single proportional segment rendered inside [ThemedStackedTrack]. */
@Immutable
data class TrackSegment(
    val fraction: Float,
    val color: Color,
)

/**
 * Theme-adapted linear progress/meter track with a recessed [LinkpointColors.trackFill]
 * interior and a 1dp [LinkpointColors.trackOutline] border (WCAG 2.2 SC 1.4.11, G209).
 */
@Composable
fun ThemedLinearTrack(
    progress: Float,
    modifier: Modifier = Modifier,
    fillColor: Color = MaterialTheme.colorScheme.primary,
    trackFillColor: Color = LocalLinkpoint.current.trackFill,
    borderColor: Color = LocalLinkpoint.current.trackOutline,
    height: Dp = 6.dp,
    shape: Shape = RoundedCornerShape(999.dp),
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(trackFillColor)
            .border(1.dp, borderColor, shape),
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction = clamped)
                    .background(fillColor),
            )
        }
    }
}

/**
 * Theme-adapted multi-segment stacked bar with a recessed [LinkpointColors.trackFill]
 * interior and a 1dp [LinkpointColors.trackOutline] border (WCAG 2.2 SC 1.4.11, G209).
 */
@Composable
fun ThemedStackedTrack(
    segments: List<TrackSegment>,
    modifier: Modifier = Modifier,
    trackFillColor: Color = LocalLinkpoint.current.trackFill,
    borderColor: Color = LocalLinkpoint.current.trackOutline,
    height: Dp = 16.dp,
    shape: Shape = RoundedCornerShape(8.dp),
    minSegmentWidth: Dp = 3.dp,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(trackFillColor)
            .border(1.dp, borderColor, shape),
    ) {
        var cursorX = 0f
        val minNonZeroPx = minSegmentWidth.toPx()
        for (segment in segments) {
            if (segment.fraction <= 0f || cursorX >= size.width) continue
            val rawW = segment.fraction.coerceIn(0f, 1f) * size.width
            val w = maxOf(minNonZeroPx, rawW).coerceAtMost(size.width - cursorX)
            if (w > 0f) {
                drawRect(
                    color = segment.color,
                    topLeft = Offset(cursorX, 0f),
                    size = Size(w, size.height),
                )
                cursorX += w
            }
        }
    }
}
