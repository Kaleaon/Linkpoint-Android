package app.linkpoint.viewer.ui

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.PresetGroupHeaderIndicator
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.LocalThemedSurfaceBackdropColor
import app.linkpoint.viewer.ui.components.PipBoyDecorativeGlyph
import app.linkpoint.viewer.ui.components.StargateChevronBadge
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.feature.settings.R as FeatureSettingsR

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
        title = viewerStringResource("settings_brand_header_title", "Linkpoint Settings"),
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
                    text = SettingsThemeStyle.formatTitle(viewerStringResource("shell_brand_linkpoint_viewer", "Linkpoint Viewer"), layout),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.primary,
                )
                Text(
                    text =
                    viewerStringResource(
                        "settings_settings_theme_style_v",
                        "%1\$s · v%2\$s",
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
                        text = stringResource(FeatureSettingsR.string.settings_settings_theme_style_graphics_badge, activeGraphicsLabel),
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
                        .themedBorder(
                            color = cs.outlineVariant,
                            width = 0.5.dp,
                            shape = SettingsThemeStyle.badgeShape(layout),
                            allowOnTonal = true,
                        ),
                )
            }
        }
        Text(
            text = stringResource(FeatureSettingsR.string.settings_settings_theme_style_linkpoint_is_an_open_source),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
        FeatureSettingsHostBridge.host.UpdateSettingsRow(host)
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
            .padding(top = LocalLinkpointLook.current.densityTokens.compactSpacing, bottom = 2.dp),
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
                StargateChevronBadge(
                    accentColor = groupAccent,
                    surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: cs.surface,
                    highContrast = LocalHighContrastEnabled.current || look.highContrast,
                    testTag = "preset_group_indicator_stargate_chevron",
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

            PresetGroupHeaderIndicator.ART_DECO_DIAMOND -> {
                Text(
                    text = "◆",
                    style = MaterialTheme.typography.labelSmall,
                    color = groupAccent,
                    modifier = Modifier
                        .testTag("preset_group_indicator_art_deco")
                        .clearAndSetSemantics {},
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
                                .themedBorder(
                                    color = cs.outlineVariant,
                                    width = 0.75.dp,
                                    shape = shape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.microSpacing))
        SettingsAccentBadge(
            text = viewerPluralStringResource("settings_settings_theme_style_preset_count_badge", "%1\$d preset", "%1\$d presets", count, count),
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
