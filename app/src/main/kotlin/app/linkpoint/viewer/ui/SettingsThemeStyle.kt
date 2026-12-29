package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.PresetGroupHeaderIndicator
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleTypographyRole
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.brutalistAwareBorderColor
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.PipBoyDecorativeGlyph
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.update.UpdateSettingsRow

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
        PaletteFamily.ALL -> R.string.settings_settings_theme_style_tagline_all
        PaletteFamily.TERMINAL_NEON -> R.string.settings_settings_theme_style_tagline_terminal_neon
        PaletteFamily.CONSOLE_AMBER -> R.string.settings_settings_theme_style_tagline_console_amber
        PaletteFamily.METAL_JEWEL -> R.string.settings_settings_theme_style_tagline_metal_jewel
        PaletteFamily.DAYLIGHT -> R.string.settings_settings_theme_style_tagline_daylight
        PaletteFamily.DYNAMIC -> R.string.settings_settings_theme_style_tagline_dynamic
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
        PaletteFamily.DAYLIGHT -> colorScheme.secondary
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

        PaletteFamily.METAL_JEWEL -> {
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

        PaletteFamily.DAYLIGHT, PaletteFamily.ALL, PaletteFamily.DYNAMIC -> {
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
internal data class SettingsAccentBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
)

internal fun resolveSettingsAccentBadgeColors(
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
    val border = if (layout.navChrome == NavChrome.TOP_PIVOT) {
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
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
        )
    }
}

/**
 * Themed hero banner at the top of [SettingsScreen], reflecting the active Layout Pack chrome,
 * Colour Pack swatches, and Palette Preset Group identity.
 */
@Composable
fun SettingsHeroBanner(
    host: ViewerHost,
    palette: PaletteDef,
    layout: LayoutPack,
    activeGraphicsLabel: String,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val group = palette.family()
    val accent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.OVERVIEW, group, cs, lp)

    val layoutName = layout.localizedName()
    val paletteName = palette.localizedName()

    ThemedToolPanel(
        title = stringResource(R.string.settings_brand_header_title),
        subtitle = "$layoutName · $paletteName · ${stringResource(group.labelRes)}",
        accentColor = accent,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            LinkpointLogo(Modifier.size(64.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                val context = LocalContext.current
                val appVersion = remember(context) { AppVersion.read(context) }
                Text(
                    text = SettingsThemeStyle.formatTitle(stringResource(R.string.shell_brand_linkpoint_viewer), layout),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.primary,
                )
                Text(
                    text =
                    stringResource(
                        R.string.settings_settings_theme_style_v,
                        ViewerIdentity.CHANNEL,
                        appVersion.versionName,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    SettingsAccentBadge(
                        text = stringResource(group.labelRes),
                        accent = SettingsThemeStyle.presetGroupAccent(group, cs, lp),
                    )
                    SettingsAccentBadge(text = layoutName, accent = cs.secondary)
                    SettingsAccentBadge(
                        text = stringResource(
                            R.string.settings_settings_theme_style_graphics_badge,
                            activeGraphicsLabel,
                        ),
                        accent = lp.ok,
                    )
                }
            }
        }
        // Live theme swatch strip showing current scheme's semantic tokens.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            val swatches =
                listOf(cs.background, cs.surfaceContainerHigh, cs.primary, cs.secondary, cs.tertiary, lp.ok, lp.warn)
            for (sw in swatches) {
                Box(
                    modifier =
                    Modifier
                        .weight(1f)
                        .height(8.dp)
                        .clip(SettingsThemeStyle.badgeShape(layout))
                        .background(sw)
                        .themedBorder(color = cs.outlineVariant, width = 0.5.dp, shape = SettingsThemeStyle.badgeShape(layout)),
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_settings_theme_style_linkpoint_is_an_open_source),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
        UpdateSettingsRow(host)
    }
}

/**
 * Themed header banner for each [PaletteFamily] preset group inside [AppearancePicker] & [SettingsScreen].
 * Displays the group label, descriptive tagline, preset count, optional active preset indicator,
 * representative colour swatches when minimized, and an expand/collapse indicator.
 */
@Composable
fun PresetGroupHeaderStrip(
    family: PaletteFamily,
    count: Int,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
    activePresetName: String? = null,
    previewColors: List<Color> = emptyList(),
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val groupAccent = SettingsThemeStyle.presetGroupAccent(family, cs, lp)
    val shape = SettingsThemeStyle.badgeShape(layout)

    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { heading() }
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        when (look.presetGroupHeaderIndicator) {
            PresetGroupHeaderIndicator.LCARS_PILL_CAP -> {
                val lcars = look.lcars
                LcarsPillCap(
                    color = groupAccent,
                    width = lcars.settingsCapWidth,
                    height = lcars.settingsCapHeight,
                    shape = lcars.pillShape,
                )
            }

            PresetGroupHeaderIndicator.TERMINAL_COLONS -> {
                Text(
                    text = "::",
                    style = MaterialTheme.typography.labelMedium,
                    color = groupAccent,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }

            PresetGroupHeaderIndicator.PIP_BOY_BRACKETS -> {
                PipBoyDecorativeGlyph(
                    glyph = "[::]",
                    style = MaterialTheme.typography.labelMedium,
                    color = groupAccent,
                    testTagValue = "preset_group_indicator_pip_boy",
                )
            }

            PresetGroupHeaderIndicator.STARGATE_CHEVRON -> {
                Box(
                    Modifier
                        .size(width = 14.dp, height = 6.dp)
                        .clip(ChamferedCornerShape(2.dp))
                        .background(groupAccent),
                )
            }

            PresetGroupHeaderIndicator.VERTICAL_RULE -> {
                Box(Modifier.size(width = 3.dp, height = 16.dp).background(groupAccent))
            }

            PresetGroupHeaderIndicator.METRO_BAR -> {
                Box(Modifier.size(width = 3.dp, height = 18.dp).background(groupAccent))
            }

            PresetGroupHeaderIndicator.MAC_AQUA_GEL -> {
                Box(
                    Modifier
                        .size(width = 18.dp, height = 10.dp)
                        .clip(look.badgeShape)
                        .macAquaGel(base = groupAccent, highlight = lp.specularHighlight, cornerRadius = 999.dp)
                        .testTag("preset_group_indicator_mac_aqua"),
                )
            }

            PresetGroupHeaderIndicator.FRUTIGER_AERO_GLOSS -> {
                val useAeroGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
                Box(
                    Modifier
                        .size(width = 18.dp, height = 10.dp)
                        .clip(look.badgeShape)
                        .then(
                            if (useAeroGloss) {
                                Modifier.frutigerAeroGloss(cornerRadius = 999.dp, tint = groupAccent)
                            } else {
                                Modifier.background(groupAccent)
                            },
                        )
                        .testTag("preset_group_indicator_frutiger_aero"),
                )
            }

            PresetGroupHeaderIndicator.CYBERPUNK_SLASH -> {
                Text(
                    text = "[//]",
                    style = MaterialTheme.typography.labelMedium.copy(
                        letterSpacing = layout.headerLetterSpacing.sp,
                    ),
                    color = groupAccent,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }

            PresetGroupHeaderIndicator.M3_EXPRESSIVE_PILL -> {
                Box(
                    Modifier
                        .size(width = 4.dp, height = 16.dp)
                        .clip(look.badgeShape)
                        .background(groupAccent),
                )
            }

            PresetGroupHeaderIndicator.WINAMP_LED_BAR -> {
                Box(
                    Modifier
                        .size(width = 12.dp, height = 4.dp)
                        .background(groupAccent),
                )
            }

            PresetGroupHeaderIndicator.WIN95_BEVEL_SQUARE -> {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(groupAccent)
                        .bevel3DFrame(raised = true, thickness = 1.dp),
                )
            }

            PresetGroupHeaderIndicator.ORBITAL_BEACON -> {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(look.hudStatusIndicatorShape)
                        .background(groupAccent),
                )
            }

            PresetGroupHeaderIndicator.BRUTALIST_BLOCK -> {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(look.badgeShape)
                        .background(groupAccent),
                )
            }

            PresetGroupHeaderIndicator.TACTILE_DOT -> {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(look.badgeShape)
                        .background(groupAccent),
                )
            }

            PresetGroupHeaderIndicator.SOFT_BADGE_DOT -> {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(shape)
                        .background(groupAccent),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Text(
                    text = SettingsThemeStyle.formatTitle(stringResource(family.labelRes), layout),
                    style =
                    MaterialTheme.typography.labelLarge.copy(
                        letterSpacing = layout.headerLetterSpacing.sp,
                    ),
                    color = groupAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!activePresetName.isNullOrBlank()) {
                    SettingsAccentBadge(text = activePresetName, accent = cs.primary)
                }
            }
            Text(
                text = stringResource(SettingsThemeStyle.presetGroupTaglineRes(family)),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded != true && previewColors.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    for (sw in previewColors.take(6)) {
                        Box(
                            modifier =
                            Modifier
                                .size(width = 16.dp, height = 8.dp)
                                .clip(shape)
                                .background(sw)
                                .themedBorder(color = cs.outlineVariant, width = 0.75.dp, shape = shape),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        SettingsAccentBadge(
            text = pluralStringResource(R.plurals.settings_settings_theme_style_preset_count_badge, count, count),
            accent = groupAccent,
        )
        if (expanded != null) {
            Icon(
                imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                contentDescription = null,
                tint = groupAccent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
