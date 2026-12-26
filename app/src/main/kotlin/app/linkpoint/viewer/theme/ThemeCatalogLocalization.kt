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
    LayoutPacks.TERMINAL.key -> R.string.settings_theme_pack_terminal_name
    LayoutPacks.PIP_BOY.key -> R.string.settings_theme_pack_pipboy_name
    LayoutPacks.WIN95.key -> R.string.settings_theme_pack_win95_name
    LayoutPacks.SWISS.key -> R.string.settings_theme_pack_swiss_name
    LayoutPacks.BRUTALIST.key -> R.string.settings_theme_pack_brutalist_name
    LayoutPacks.SKEUOMORPH.key -> R.string.settings_theme_pack_skeuomorph_name
    LayoutPacks.LCARS.key -> R.string.settings_theme_pack_lcars_name
    LayoutPacks.METRO.key -> R.string.settings_theme_pack_metro_name
    LayoutPacks.FRUTIGER_AERO.key -> R.string.settings_theme_pack_frutiger_aero_name
    LayoutPacks.RULE_RAIL.key -> R.string.settings_theme_pack_rule_rail_name
    LayoutPacks.PRESS.key -> R.string.settings_theme_pack_press_name
    LayoutPacks.LIQUID_GLASS.key -> R.string.settings_theme_pack_liquid_glass_name
    LayoutPacks.M3_EXPRESSIVE.key -> R.string.settings_theme_pack_m3_expressive_name
    LayoutPacks.CYBERPUNK.key -> R.string.settings_theme_pack_cyberpunk_name
    LayoutPacks.POLISHED.key -> R.string.settings_theme_pack_polished_name
    LayoutPacks.ORBITAL.key -> R.string.settings_theme_pack_orbital_name
    LayoutPacks.COMPACT.key -> R.string.settings_theme_pack_compact_name
    LayoutPacks.STARGATE.key -> R.string.settings_theme_pack_stargate_name
    LayoutPacks.WINAMP.key -> R.string.settings_theme_pack_winamp_name
    LayoutPacks.PSP_XMB.key -> R.string.settings_theme_pack_psp_xmb_name
    LayoutPacks.MAC_AQUA.key -> R.string.settings_theme_pack_mac_aqua_name
    else -> null
}

@StringRes
fun LayoutPack.localizedSubtitleResOrNull(): Int? = when (key) {
    LayoutPacks.TERMINAL.key -> R.string.settings_theme_pack_terminal_subtitle
    LayoutPacks.PIP_BOY.key -> R.string.settings_theme_pack_pipboy_subtitle
    LayoutPacks.WIN95.key -> R.string.settings_theme_pack_win95_subtitle
    LayoutPacks.SWISS.key -> R.string.settings_theme_pack_swiss_subtitle
    LayoutPacks.BRUTALIST.key -> R.string.settings_theme_pack_brutalist_subtitle
    LayoutPacks.SKEUOMORPH.key -> R.string.settings_theme_pack_skeuomorph_subtitle
    LayoutPacks.LCARS.key -> R.string.settings_theme_pack_lcars_subtitle
    LayoutPacks.METRO.key -> R.string.settings_theme_pack_metro_subtitle
    LayoutPacks.FRUTIGER_AERO.key -> R.string.settings_theme_pack_frutiger_aero_subtitle
    LayoutPacks.RULE_RAIL.key -> R.string.settings_theme_pack_rule_rail_subtitle
    LayoutPacks.PRESS.key -> R.string.settings_theme_pack_press_subtitle
    LayoutPacks.LIQUID_GLASS.key -> R.string.settings_theme_pack_liquid_glass_subtitle
    LayoutPacks.M3_EXPRESSIVE.key -> R.string.settings_theme_pack_m3_expressive_subtitle
    LayoutPacks.CYBERPUNK.key -> R.string.settings_theme_pack_cyberpunk_subtitle
    LayoutPacks.POLISHED.key -> R.string.settings_theme_pack_polished_subtitle
    LayoutPacks.ORBITAL.key -> R.string.settings_theme_pack_orbital_subtitle
    LayoutPacks.COMPACT.key -> R.string.settings_theme_pack_compact_subtitle
    LayoutPacks.STARGATE.key -> R.string.settings_theme_pack_stargate_subtitle
    LayoutPacks.WINAMP.key -> R.string.settings_theme_pack_winamp_subtitle
    LayoutPacks.PSP_XMB.key -> R.string.settings_theme_pack_psp_xmb_subtitle
    LayoutPacks.MAC_AQUA.key -> R.string.settings_theme_pack_mac_aqua_subtitle
    else -> null
}

@StringRes
fun PaletteDef.localizedNameResOrNull(): Int? = when (key) {
    "ink" -> R.string.settings_theme_palette_ink_name
    "pipboy_green" -> R.string.settings_theme_palette_pipboy_green_name
    "pipboy_amber" -> R.string.settings_theme_palette_pipboy_amber_name
    "vaporwave" -> R.string.settings_theme_palette_vaporwave_name
    "retro_os" -> R.string.settings_theme_palette_retro_os_name
    "cassette" -> R.string.settings_theme_palette_cassette_name
    "bauhaus" -> R.string.settings_theme_palette_bauhaus_name
    "midcentury" -> R.string.settings_theme_palette_midcentury_name
    "vaulttec" -> R.string.settings_theme_palette_vaulttec_name
    "lcars" -> R.string.settings_theme_palette_lcars_name
    "lcars_blue" -> R.string.settings_theme_palette_lcars_blue_name
    "metro" -> R.string.settings_theme_palette_metro_name
    "metro_zune" -> R.string.settings_theme_palette_metro_zune_name
    "metro_magenta" -> R.string.settings_theme_palette_metro_magenta_name
    "aero" -> R.string.settings_theme_palette_aero_name
    "navy" -> R.string.settings_theme_palette_navy_name
    "paper" -> R.string.settings_theme_palette_paper_name
    "deco" -> R.string.settings_theme_palette_deco_name
    "noir" -> R.string.settings_theme_palette_noir_name
    "emerald" -> R.string.settings_theme_palette_emerald_name
    "amber" -> R.string.settings_theme_palette_amber_name
    "crimson" -> R.string.settings_theme_palette_crimson_name
    "nouveau" -> R.string.settings_theme_palette_nouveau_name
    "aurora" -> R.string.settings_theme_palette_aurora_name
    "burgundy" -> R.string.settings_theme_palette_burgundy_name
    "calm" -> R.string.settings_theme_palette_calm_name
    "charcoal" -> R.string.settings_theme_palette_charcoal_name
    "deep" -> R.string.settings_theme_palette_deep_name
    "forest" -> R.string.settings_theme_palette_forest_name
    "rose" -> R.string.settings_theme_palette_rose_name
    "royalb" -> R.string.settings_theme_palette_royalb_name
    "royals" -> R.string.settings_theme_palette_royals_name
    "slatec" -> R.string.settings_theme_palette_slatec_name
    "slateg" -> R.string.settings_theme_palette_slateg_name
    "solarpunk" -> R.string.settings_theme_palette_solarpunk_name
    "cobalt" -> R.string.settings_theme_palette_cobalt_name
    "gold" -> R.string.settings_theme_palette_gold_name
    "lcars_tng" -> R.string.settings_theme_palette_lcars_tng_name
    "metro_cyan" -> R.string.settings_theme_palette_metro_cyan_name
    "stargate_atlantis" -> R.string.settings_theme_palette_stargate_atlantis_name
    "stargate_sg1" -> R.string.settings_theme_palette_stargate_sg1_name
    "material_design" -> R.string.settings_theme_palette_material_design_name
    "material_design_dark" -> R.string.settings_theme_palette_material_design_dark_name
    "liquid_glass" -> R.string.settings_theme_palette_liquid_glass_name
    "liquid_glass_dark" -> R.string.settings_theme_palette_liquid_glass_dark_name
    "cyberv" -> R.string.settings_theme_palette_cyberv_name
    "phosphor" -> R.string.settings_theme_palette_phosphor_name
    "obsidian_copper" -> R.string.settings_theme_palette_obsidian_copper_name
    "celestial" -> R.string.settings_theme_palette_celestial_name
    "frost" -> R.string.settings_theme_palette_frost_name
    "parchment" -> R.string.settings_theme_palette_parchment_name
    "pipboy_blue" -> R.string.settings_theme_palette_pipboy_blue_name
    "pipboy_white" -> R.string.settings_theme_palette_pipboy_white_name
    "synthwave" -> R.string.settings_theme_palette_synthwave_name
    "cyber_ice" -> R.string.settings_theme_palette_cyber_ice_name
    "lcars_picard" -> R.string.settings_theme_palette_lcars_picard_name
    "stargate_destiny" -> R.string.settings_theme_palette_stargate_destiny_name
    "pipboy_manual" -> R.string.settings_theme_palette_pipboy_manual_name
    "liquid_sky" -> R.string.settings_theme_palette_liquid_sky_name
    "winamp_classic" -> R.string.settings_theme_palette_winamp_classic_name
    "aero_aurora" -> R.string.settings_theme_palette_aero_aurora_name
    "xmb_wave" -> R.string.settings_theme_palette_xmb_wave_name
    "win95_classic" -> R.string.settings_theme_palette_win95_classic_name
    "aqua_pinstripe" -> R.string.settings_theme_palette_aqua_pinstripe_name
    Palettes.MATERIAL_YOU_KEY -> R.string.settings_theme_palette_material_you_name
    else -> null
}

@StringRes
fun PaletteDef.localizedNoteResOrNull(): Int? = when (key) {
    "ink" -> R.string.settings_theme_palette_ink_note
    "pipboy_green" -> R.string.settings_theme_palette_pipboy_green_note
    "pipboy_amber" -> R.string.settings_theme_palette_pipboy_amber_note
    "vaporwave" -> R.string.settings_theme_palette_vaporwave_note
    "retro_os" -> R.string.settings_theme_palette_retro_os_note
    "cassette" -> R.string.settings_theme_palette_cassette_note
    "bauhaus" -> R.string.settings_theme_palette_bauhaus_note
    "midcentury" -> R.string.settings_theme_palette_midcentury_note
    "vaulttec" -> R.string.settings_theme_palette_vaulttec_note
    "lcars" -> R.string.settings_theme_palette_lcars_note
    "lcars_blue" -> R.string.settings_theme_palette_lcars_blue_note
    "metro" -> R.string.settings_theme_palette_metro_note
    "metro_zune" -> R.string.settings_theme_palette_metro_zune_note
    "metro_magenta" -> R.string.settings_theme_palette_metro_magenta_note
    "aero" -> R.string.settings_theme_palette_aero_note
    "navy" -> R.string.settings_theme_palette_navy_note
    "paper" -> R.string.settings_theme_palette_paper_note
    "deco" -> R.string.settings_theme_palette_deco_note
    "noir" -> R.string.settings_theme_palette_noir_note
    "emerald" -> R.string.settings_theme_palette_emerald_note
    "amber" -> R.string.settings_theme_palette_amber_note
    "crimson" -> R.string.settings_theme_palette_crimson_note
    "nouveau" -> R.string.settings_theme_palette_nouveau_note
    "aurora" -> R.string.settings_theme_palette_aurora_note
    "burgundy" -> R.string.settings_theme_palette_burgundy_note
    "calm" -> R.string.settings_theme_palette_calm_note
    "charcoal" -> R.string.settings_theme_palette_charcoal_note
    "deep" -> R.string.settings_theme_palette_deep_note
    "forest" -> R.string.settings_theme_palette_forest_note
    "rose" -> R.string.settings_theme_palette_rose_note
    "royalb" -> R.string.settings_theme_palette_royalb_note
    "royals" -> R.string.settings_theme_palette_royals_note
    "slatec" -> R.string.settings_theme_palette_slatec_note
    "slateg" -> R.string.settings_theme_palette_slateg_note
    "solarpunk" -> R.string.settings_theme_palette_solarpunk_note
    "cobalt" -> R.string.settings_theme_palette_cobalt_note
    "gold" -> R.string.settings_theme_palette_gold_note
    "lcars_tng" -> R.string.settings_theme_palette_lcars_tng_note
    "metro_cyan" -> R.string.settings_theme_palette_metro_cyan_note
    "stargate_atlantis" -> R.string.settings_theme_palette_stargate_atlantis_note
    "stargate_sg1" -> R.string.settings_theme_palette_stargate_sg1_note
    "material_design" -> R.string.settings_theme_palette_material_design_note
    "material_design_dark" -> R.string.settings_theme_palette_material_design_dark_note
    "liquid_glass" -> R.string.settings_theme_palette_liquid_glass_note
    "liquid_glass_dark" -> R.string.settings_theme_palette_liquid_glass_dark_note
    "cyberv" -> R.string.settings_theme_palette_cyberv_note
    "phosphor" -> R.string.settings_theme_palette_phosphor_note
    "obsidian_copper" -> R.string.settings_theme_palette_obsidian_copper_note
    "celestial" -> R.string.settings_theme_palette_celestial_note
    "frost" -> R.string.settings_theme_palette_frost_note
    "parchment" -> R.string.settings_theme_palette_parchment_note
    "pipboy_blue" -> R.string.settings_theme_palette_pipboy_blue_note
    "pipboy_white" -> R.string.settings_theme_palette_pipboy_white_note
    "synthwave" -> R.string.settings_theme_palette_synthwave_note
    "cyber_ice" -> R.string.settings_theme_palette_cyber_ice_note
    "lcars_picard" -> R.string.settings_theme_palette_lcars_picard_note
    "stargate_destiny" -> R.string.settings_theme_palette_stargate_destiny_note
    "pipboy_manual" -> R.string.settings_theme_palette_pipboy_manual_note
    "liquid_sky" -> R.string.settings_theme_palette_liquid_sky_note
    "winamp_classic" -> R.string.settings_theme_palette_winamp_classic_note
    "aero_aurora" -> R.string.settings_theme_palette_aero_aurora_note
    "xmb_wave" -> R.string.settings_theme_palette_xmb_wave_note
    "win95_classic" -> R.string.settings_theme_palette_win95_classic_note
    "aqua_pinstripe" -> R.string.settings_theme_palette_aqua_pinstripe_note
    Palettes.MATERIAL_YOU_KEY -> R.string.settings_theme_palette_material_you_note
    else -> null
}

@StringRes
fun FeaturedDesignCombo.localizedLabelResOrNull(): Int? = labelRes ?: when (id) {
    "terminal_ink" -> R.string.settings_theme_combo_terminal_ink_label
    "cyberpunk_vaporwave" -> R.string.settings_theme_combo_cyberpunk_vaporwave_label
    "liquid_glass_light" -> R.string.settings_theme_combo_liquid_glass_light_label
    "pipboy_3000" -> R.string.settings_theme_combo_pipboy_3000_label
    "mojave_amber" -> R.string.settings_theme_combo_mojave_amber_label
    "pipboy_vault_blue" -> R.string.settings_theme_combo_pipboy_vault_blue_label
    "pipboy_monochrome" -> R.string.settings_theme_combo_pipboy_monochrome_label
    "pipboy_field_manual" -> R.string.settings_theme_combo_pipboy_field_manual_label
    "metro_zune_hd" -> R.string.settings_theme_combo_metro_zune_hd_label
    "winamp_classic_combo" -> R.string.settings_theme_combo_winamp_classic_combo_label
    "win95_desktop" -> R.string.settings_theme_combo_win95_desktop_label
    "frutiger_aero_glass" -> R.string.settings_theme_combo_frutiger_aero_glass_label
    "psp_xmb_wave" -> R.string.settings_theme_combo_psp_xmb_wave_label
    "mac_aqua_gel" -> R.string.settings_theme_combo_mac_aqua_gel_label
    "stargate_atlantis" -> R.string.settings_theme_combo_stargate_atlantis_label
    "m3_material_you" -> R.string.settings_theme_combo_material_you_label
    "m3_expressive_dark" -> R.string.settings_theme_combo_m3_expressive_dark_label
    "lcars_tng" -> R.string.settings_theme_combo_lcars_tng_label
    "art_deco_gold" -> R.string.settings_theme_combo_art_deco_gold_label
    "skeuomorph_cassette" -> R.string.settings_theme_combo_skeuomorph_cassette_label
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
