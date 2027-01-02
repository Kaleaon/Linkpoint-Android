package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.isDynamicColorSupported
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.theme.localizedNote
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun PalettePolarityIcon(
    isLight: Boolean,
    tint: Color,
) {
    Icon(
        imageVector = if (isLight) LinkpointIcons.System.LightMode else LinkpointIcons.System.DarkMode,
        contentDescription = stringResource(
            if (isLight) {
                FeatureSettingsR.string.settings_appearance_palette_light_cd
            } else {
                FeatureSettingsR.string.settings_appearance_palette_dark_cd
            },
        ),
        modifier = Modifier.size(13.dp),
        tint = tint,
    )
}

@Composable
fun MaterialYouPaletteTile(
    selected: Boolean,
    swatches: List<Color>,
    onClick: () -> Unit,
) {
    val activeLayout = LocalLinkpointLayout.current
    val tileLook = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val systemDarkTheme = isSystemInDarkTheme()
    val bgColor = if (selected) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
        containerColor = bgColor,
        contentColor = cs.onSurface,
        border = resolveMaterialYouPaletteTileBorder(
            look = tileLook,
            selected = selected,
            colorScheme = cs,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(
                Palettes.MATERIAL_YOU.localizedName(),
                activeLayout,
                preserveProperNoun = true,
            ),
            summary = stringResource(
                if (isDynamicColorSupported()) {
                    ViewerResourceBridge.stringResByName("settings_theme_palette_material_you_note", "Dynamic wallpaper colors following system dark mode")
                } else {
                    FeatureSettingsR.string.settings_theme_palette_material_you_fallback_note
                },
            ),
            selected = selected,
            onClick = onClick,
            modifier = Modifier
                .padding(horizontal = LocalLinkpointLook.current.densityTokens.microSpacing, vertical = 2.dp)
                .testTag("palette_${Palettes.MATERIAL_YOU_KEY}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    for (swatch in swatches) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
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
            },
            titleAccessory = {
                PalettePolarityIcon(
                    isLight = !systemDarkTheme,
                    tint = if (selected) contentCs.primary else contentCs.onSurfaceVariant,
                )
            },
        )
    }
}

@Composable
fun PaletteRow(
    palette: PaletteDef,
    groupAccent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLayout = LocalLinkpointLayout.current
    val tileLook = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val bgColor = if (selected) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
        containerColor = bgColor,
        contentColor = cs.onSurface,
        border = resolvePaletteRowBorder(
            activeLayout = activeLayout,
            look = tileLook,
            selected = selected,
            groupAccent = groupAccent,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedRadioRow(
            title = SettingsThemeStyle.formatTitle(
                palette.localizedName(),
                activeLayout,
                preserveProperNoun = true,
            ),
            summary = palette.localizedNote(),
            selected = selected,
            onClick = onClick,
            modifier = Modifier
                .padding(horizontal = LocalLinkpointLook.current.densityTokens.microSpacing, vertical = 2.dp)
                .testTag("palette_${palette.key}"),
            leadingPreview = {
                Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    for (k in listOf("bg", "surf", "pri", "sec", "sec2")) {
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(LocalLinkpointLook.current.badgeShape)
                                .background(Color(palette.c.getValue(k)))
                                .themedBorder(
                                    color = contentCs.outlineVariant,
                                    width = 0.75.dp,
                                    shape = LocalLinkpointLook.current.badgeShape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
            },
            titleAccessory = {
                PalettePolarityIcon(
                    isLight = palette.light,
                    tint = if (selected) groupAccent else contentCs.onSurfaceVariant,
                )
            },
        )
    }
}
