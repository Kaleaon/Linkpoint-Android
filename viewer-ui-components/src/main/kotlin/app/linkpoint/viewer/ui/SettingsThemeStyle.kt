package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleTypographyRole
import app.linkpoint.viewer.theme.brutalistAwareBorderColor
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.shouldSuppressTonalSurfaceBorder
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Logical section roles on [SettingsScreen] so each theme + preset group assigns distinct semantic accents. */
enum class SettingsSectionRole {
    OVERVIEW,
    APPEARANCE,
    NOTIFICATIONS,
    CONNECTIVITY,
    GRAPHICS,
    CONTROLS,
    ADVANCED,
    STORAGE,
    DIAGNOSTICS,
}

/**
 * Pure, JVM-testable theme & preset-group styling contract for [SettingsScreen] and [AppearancePicker].
 * Adapts section accents, spacing, button/badge shapes, and preset-group labels to all [LayoutPack]s
 * (resolved exhaustively per [NavChrome] via [LookResolver]) and all 4 [PaletteFamily] preset groups
 * using only Material 3 [ColorScheme] and [LinkpointColors] tokens.
 */
object SettingsThemeStyle {
    fun presetGroupTaglineRes(family: PaletteFamily): Int = when (family) {
        PaletteFamily.ALL -> UiComponentsR.string.settings_settings_theme_style_tagline_all
        PaletteFamily.TERMINAL_NEON -> UiComponentsR.string.settings_settings_theme_style_tagline_terminal_neon
        PaletteFamily.CONSOLE_AMBER -> UiComponentsR.string.settings_settings_theme_style_tagline_console_amber
        PaletteFamily.METAL_JEWEL -> UiComponentsR.string.settings_settings_theme_style_tagline_metal_jewel
        PaletteFamily.MODERN_DARK -> ViewerResourceBridge.stringResByName("settings_settings_theme_style_tagline_modern_dark", "Modern dark glass, metro & expressive themes")
        PaletteFamily.DAYLIGHT -> ViewerResourceBridge.stringResByName("settings_settings_theme_style_tagline_daylight", "High-legibility paper, aero, civic & glacial light themes")
        PaletteFamily.MODERN_DARK -> UiComponentsR.string.settings_settings_theme_style_tagline_all
        PaletteFamily.DYNAMIC -> UiComponentsR.string.settings_settings_theme_style_tagline_dynamic
    }

    fun formatTitle(
        raw: String,
        layout: LayoutPack,
        preserveProperNoun: Boolean = false,
    ): String = when {
        layout.uppercaseHeaders -> raw.uppercase()

        !preserveProperNoun &&
            LookResolver.sectionTitleChromeFor(layout).typographyRole == SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE ->
            raw.lowercase()

        else -> raw
    }

    fun badgeFontFamily(
        layout: LayoutPack,
        fallback: FontFamily?,
    ): FontFamily? = if (layout.uppercaseHeaders) layout.displayFontFamily else fallback

    fun badgeLetterSpacing(layout: LayoutPack): TextUnit = if (layout.uppercaseHeaders) {
        layout.headerLetterSpacing.coerceAtMost(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING).sp
    } else {
        0.2.sp
    }

    fun listSpacing(layout: LayoutPack): Dp = LookResolver.listSpacingFor(layout)

    fun buttonShape(layout: LayoutPack): Shape = LookResolver.buttonShapeFor(layout)

    fun badgeShape(layout: LayoutPack): Shape = LookResolver.badgeShapeFor(layout)

    /** Primary signature accent for a palette preset group (uses only active ColorScheme/LinkpointColors tokens). */
    fun presetGroupAccent(
        family: PaletteFamily,
        colorScheme: ColorScheme,
        extra: LinkpointColors,
    ): Color = when (family) {
        PaletteFamily.ALL -> colorScheme.primary
        PaletteFamily.TERMINAL_NEON -> extra.info
        PaletteFamily.CONSOLE_AMBER -> colorScheme.primary
        PaletteFamily.METAL_JEWEL -> colorScheme.tertiary
        PaletteFamily.MODERN_DARK -> colorScheme.secondary
        PaletteFamily.DAYLIGHT -> colorScheme.secondary
        PaletteFamily.MODERN_DARK -> colorScheme.primary
        PaletteFamily.DYNAMIC -> colorScheme.primary
    }

    /**
     * Resolves a distinct, theme-harmonious accent color for each Settings section according to
     * both the section role and the active [PaletteFamily] preset group.
     */
    fun sectionAccent(
        role: SettingsSectionRole,
        family: PaletteFamily,
        colorScheme: ColorScheme,
        extra: LinkpointColors,
    ): Color = when (family) {
        PaletteFamily.TERMINAL_NEON -> {
            when (role) {
                SettingsSectionRole.OVERVIEW -> colorScheme.primary
                SettingsSectionRole.APPEARANCE -> colorScheme.tertiary
                SettingsSectionRole.NOTIFICATIONS -> extra.info
                SettingsSectionRole.CONNECTIVITY -> colorScheme.secondary
                SettingsSectionRole.GRAPHICS -> extra.ok
                SettingsSectionRole.CONTROLS -> extra.info
                SettingsSectionRole.ADVANCED -> extra.warn
                SettingsSectionRole.STORAGE -> colorScheme.secondary
                SettingsSectionRole.DIAGNOSTICS -> extra.badge
            }
        }

        PaletteFamily.CONSOLE_AMBER -> {
            when (role) {
                SettingsSectionRole.OVERVIEW -> colorScheme.primary
                SettingsSectionRole.APPEARANCE -> colorScheme.secondary
                SettingsSectionRole.NOTIFICATIONS -> extra.info
                SettingsSectionRole.CONNECTIVITY -> extra.ok
                SettingsSectionRole.GRAPHICS -> colorScheme.tertiary
                SettingsSectionRole.CONTROLS -> extra.warn
                SettingsSectionRole.ADVANCED -> colorScheme.secondary
                SettingsSectionRole.STORAGE -> extra.info
                SettingsSectionRole.DIAGNOSTICS -> colorScheme.primary
            }
        }

        PaletteFamily.METAL_JEWEL, PaletteFamily.MODERN_DARK -> {
            when (role) {
                SettingsSectionRole.OVERVIEW -> colorScheme.primary
                SettingsSectionRole.APPEARANCE -> colorScheme.tertiary
                SettingsSectionRole.NOTIFICATIONS -> extra.info
                SettingsSectionRole.CONNECTIVITY -> colorScheme.secondary
                SettingsSectionRole.GRAPHICS -> colorScheme.primary
                SettingsSectionRole.CONTROLS -> extra.info
                SettingsSectionRole.ADVANCED -> extra.warn
                SettingsSectionRole.STORAGE -> colorScheme.secondary
                SettingsSectionRole.DIAGNOSTICS -> extra.badge
            }
        }

        PaletteFamily.DAYLIGHT, PaletteFamily.ALL, PaletteFamily.MODERN_DARK, PaletteFamily.DYNAMIC -> {
            when (role) {
                SettingsSectionRole.OVERVIEW -> colorScheme.primary
                SettingsSectionRole.APPEARANCE -> colorScheme.secondary
                SettingsSectionRole.NOTIFICATIONS -> colorScheme.tertiary
                SettingsSectionRole.CONNECTIVITY -> extra.info
                SettingsSectionRole.GRAPHICS -> colorScheme.primary
                SettingsSectionRole.CONTROLS -> extra.info
                SettingsSectionRole.ADVANCED -> extra.warn
                SettingsSectionRole.STORAGE -> colorScheme.tertiary
                SettingsSectionRole.DIAGNOSTICS -> extra.ok
            }
        }
    }
}

/** Resolved contrast-safe colors and optional border for [SettingsAccentBadge]. */
data class SettingsAccentBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
)

fun resolveSettingsAccentBadgeColors(
    layout: LayoutPack,
    colorScheme: ColorScheme,
    look: ResolvedLook,
    accent: Color,
): SettingsAccentBadgeColors {
    val rawBg = ColorContrast.blend(colorScheme.surfaceContainerHigh, accent, 0.24f)
    val bg = if (
        maxOf(
            ColorContrast.contrastRatio(ColorContrast.WHITE, rawBg),
            ColorContrast.contrastRatio(ColorContrast.BLACK, rawBg),
        ) >= look.textFloor
    ) {
        rawBg
    } else {
        val textAnchor = if (
            ColorContrast.contrastRatio(ColorContrast.WHITE, rawBg) >=
            ColorContrast.contrastRatio(ColorContrast.BLACK, rawBg)
        ) {
            ColorContrast.WHITE
        } else {
            ColorContrast.BLACK
        }
        ColorContrast.ensureMinContrast(fg = rawBg, bg = textAnchor, minRatio = look.textFloor)
    }
    val fg = ColorContrast.ensureMinContrast(accent, bg, look.textFloor)
    val border = if (
        layout.navChrome == NavChrome.TOP_PIVOT ||
        shouldSuppressTonalSurfaceBorder(look = look, useDefaultBorder = true, border = null)
    ) {
        null
    } else {
        look.borderStroke(color = look.brutalistAwareBorderColor(accent, alpha = 0.55f), containerColor = bg)
    }
    return SettingsAccentBadgeColors(
        containerColor = bg,
        contentColor = fg,
        border = border,
    )
}

/** Small themed status/category badge pill that adapts to the active [LayoutPack] geometry & WCAG contrast. */
@Composable
fun SettingsAccentBadge(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val shape = SettingsThemeStyle.badgeShape(layout)
    val badgeColors = resolveSettingsAccentBadgeColors(
        layout = layout,
        colorScheme = cs,
        look = look,
        accent = accent,
    )
    val bg = badgeColors.containerColor
    val fg = badgeColors.contentColor
    val border = badgeColors.border

    ThemedSurface(
        modifier = modifier,
        role = ThemedSurfaceRole.BADGE,
        shape = shape,
        containerColor = bg,
        contentColor = fg,
        border = border,
        useDefaultBorder = false,
    ) {
        val baseStyle = MaterialTheme.typography.labelSmall
        Text(
            text = SettingsThemeStyle.formatTitle(text, layout),
            style = baseStyle.copy(
                fontFamily = SettingsThemeStyle.badgeFontFamily(layout, baseStyle.fontFamily),
                fontWeight = FontWeight.SemiBold,
                letterSpacing = SettingsThemeStyle.badgeLetterSpacing(layout),
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.microSpacing,
            ),
        )
    }
}
