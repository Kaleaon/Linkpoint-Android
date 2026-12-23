package app.linkpoint.viewer.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

/**
 * Resolves a localized Android string resource for canonical theme catalog metadata when available.
 *
 * Canonical English fields on [LayoutPack], [PaletteDef], and [FeaturedDesignCombo] remain intact
 * so design-token parity checks, serialization, and custom user themes continue to work unchanged.
 */
@StringRes
fun LayoutPack.localizedNameResOrNull(): Int? = when (key) {
    LayoutPacks.FRUTIGER_AERO.key -> R.string.settings_theme_pack_frutiger_aero_name
    else -> null
}

@StringRes
fun LayoutPack.localizedSubtitleResOrNull(): Int? = when (key) {
    LayoutPacks.FRUTIGER_AERO.key -> R.string.settings_theme_pack_frutiger_aero_subtitle
    else -> null
}

@StringRes
fun PaletteDef.localizedNameResOrNull(): Int? = when (key) {
    "aero" -> R.string.settings_theme_palette_aero_name
    "aero_aurora" -> R.string.settings_theme_palette_aero_aurora_name
    Palettes.MATERIAL_YOU_KEY -> R.string.settings_theme_palette_material_you_name
    else -> null
}

@StringRes
fun PaletteDef.localizedNoteResOrNull(): Int? = when (key) {
    "aero" -> R.string.settings_theme_palette_aero_note
    "aero_aurora" -> R.string.settings_theme_palette_aero_aurora_note
    Palettes.MATERIAL_YOU_KEY -> R.string.settings_theme_palette_material_you_note
    else -> null
}

@StringRes
fun FeaturedDesignCombo.localizedLabelResOrNull(): Int? = labelRes ?: when (id) {
    "art_deco_gold" -> R.string.settings_theme_combo_art_deco_gold_label
    "frutiger_aero_glass" -> R.string.settings_theme_combo_frutiger_aero_glass_label
    "m3_material_you" -> R.string.settings_theme_combo_material_you_label
    else -> null
}

@Composable
fun LayoutPack.localizedName(): String = localizedNameResOrNull()?.let { stringResource(it) } ?: name

@Composable
fun LayoutPack.localizedSubtitle(): String = localizedSubtitleResOrNull()?.let { stringResource(it) } ?: subtitle

@Composable
fun PaletteDef.localizedName(): String = localizedNameResOrNull()?.let { stringResource(it) } ?: name

@Composable
fun PaletteDef.localizedNote(): String = localizedNoteResOrNull()?.let { stringResource(it) } ?: note

@Composable
fun FeaturedDesignCombo.localizedLabel(): String = localizedLabelResOrNull()?.let { stringResource(it) } ?: label
