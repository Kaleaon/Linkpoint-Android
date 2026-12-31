package app.linkpoint.viewer.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/**
 * Resolves a localized Android string resource for canonical theme catalog metadata when available.
 *
 * Canonical English fields on [LayoutPack], [PaletteDef], and [FeaturedDesignCombo] remain intact
 * so design-token parity checks, serialization, and custom user themes continue to work unchanged.
 */
@StringRes
fun LayoutPack.localizedNameResOrNull(): Int? = when (key) {
    LayoutPacks.TERMINAL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_terminal_name", "Terminal")
    LayoutPacks.PIP_BOY.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_pipboy_name", "Pip-Boy")
    LayoutPacks.WIN95.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_win95_name", "Windows 95")
    LayoutPacks.SWISS.key -> UiComponentsR.string.settings_theme_pack_swiss_name
    LayoutPacks.BRUTALIST.key -> UiComponentsR.string.settings_theme_pack_brutalist_name
    LayoutPacks.SKEUOMORPH.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_skeuomorph_name", "Skeuomorph")
    LayoutPacks.LCARS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_lcars_name", "LCARS")
    LayoutPacks.METRO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_metro_name", "Metro")
    LayoutPacks.FRUTIGER_AERO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_frutiger_aero_name", "Frutiger Aero")
    LayoutPacks.RULE_RAIL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_rule_rail_name", "Art Deco")
    LayoutPacks.PRESS.key -> UiComponentsR.string.settings_theme_pack_press_name
    LayoutPacks.LIQUID_GLASS.key -> UiComponentsR.string.settings_theme_pack_liquid_glass_name
    LayoutPacks.M3_EXPRESSIVE.key -> UiComponentsR.string.settings_theme_pack_m3_expressive_name
    LayoutPacks.CYBERPUNK.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_cyberpunk_name", "Cyberpunk")
    LayoutPacks.POLISHED.key -> UiComponentsR.string.settings_theme_pack_polished_name
    LayoutPacks.ORBITAL.key -> UiComponentsR.string.settings_theme_pack_orbital_name
    LayoutPacks.COMPACT.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_compact_name", "Compact Dock")
    LayoutPacks.STARGATE.key -> UiComponentsR.string.settings_theme_pack_stargate_name
    LayoutPacks.WINAMP.key -> UiComponentsR.string.settings_theme_pack_winamp_name
    LayoutPacks.PSP_XMB.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_psp_xmb_name", "PSP XMB")
    LayoutPacks.MAC_AQUA.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_mac_aqua_name", "Mac OS Aqua")
    else -> null
}

@StringRes
fun LayoutPack.localizedSubtitleResOrNull(): Int? = when (key) {
    LayoutPacks.TERMINAL.key -> UiComponentsR.string.settings_theme_pack_terminal_subtitle
    LayoutPacks.PIP_BOY.key -> UiComponentsR.string.settings_theme_pack_pipboy_subtitle
    LayoutPacks.WIN95.key -> UiComponentsR.string.settings_theme_pack_win95_subtitle
    LayoutPacks.SWISS.key -> UiComponentsR.string.settings_theme_pack_swiss_subtitle
    LayoutPacks.BRUTALIST.key -> UiComponentsR.string.settings_theme_pack_brutalist_subtitle
    LayoutPacks.SKEUOMORPH.key -> UiComponentsR.string.settings_theme_pack_skeuomorph_subtitle
    LayoutPacks.LCARS.key -> UiComponentsR.string.settings_theme_pack_lcars_subtitle
    LayoutPacks.METRO.key -> UiComponentsR.string.settings_theme_pack_metro_subtitle
    LayoutPacks.FRUTIGER_AERO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_frutiger_aero_subtitle", "Glossy wet-glass sheen, aurora glow & Vista/7 luminous dock")
    LayoutPacks.RULE_RAIL.key -> UiComponentsR.string.settings_theme_pack_rule_rail_subtitle
    LayoutPacks.PRESS.key -> UiComponentsR.string.settings_theme_pack_press_subtitle
    LayoutPacks.LIQUID_GLASS.key -> UiComponentsR.string.settings_theme_pack_liquid_glass_subtitle
    LayoutPacks.M3_EXPRESSIVE.key -> UiComponentsR.string.settings_theme_pack_m3_expressive_subtitle
    LayoutPacks.CYBERPUNK.key -> UiComponentsR.string.settings_theme_pack_cyberpunk_subtitle
    LayoutPacks.POLISHED.key -> UiComponentsR.string.settings_theme_pack_polished_subtitle
    LayoutPacks.ORBITAL.key -> UiComponentsR.string.settings_theme_pack_orbital_subtitle
    LayoutPacks.COMPACT.key -> UiComponentsR.string.settings_theme_pack_compact_subtitle
    LayoutPacks.STARGATE.key -> UiComponentsR.string.settings_theme_pack_stargate_subtitle
    LayoutPacks.WINAMP.key -> UiComponentsR.string.settings_theme_pack_winamp_subtitle
    LayoutPacks.PSP_XMB.key -> UiComponentsR.string.settings_theme_pack_psp_xmb_subtitle
    LayoutPacks.MAC_AQUA.key -> UiComponentsR.string.settings_theme_pack_mac_aqua_subtitle
    else -> null
}

@StringRes
fun PaletteDef.localizedNameResOrNull(): Int? = when (key) {
    "ink" -> UiComponentsR.string.settings_theme_palette_ink_name
    "pipboy_green" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_green_name", "Pip-Boy Phosphor")
    "pipboy_amber" -> UiComponentsR.string.settings_theme_palette_pipboy_amber_name
    "vaporwave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_vaporwave_name", "Vaporwave")
    "retro_os" -> UiComponentsR.string.settings_theme_palette_retro_os_name
    "cassette" -> UiComponentsR.string.settings_theme_palette_cassette_name
    "bauhaus" -> ViewerResourceBridge.stringResByName("settings_theme_palette_bauhaus_name", "Bauhaus")
    "midcentury" -> ViewerResourceBridge.stringResByName("settings_theme_palette_midcentury_name", "Mid-Century")
    "vaulttec" -> ViewerResourceBridge.stringResByName("settings_theme_palette_vaulttec_name", "Vault-Tec")
    "lcars" -> UiComponentsR.string.settings_theme_palette_lcars_name
    "lcars_blue" -> UiComponentsR.string.settings_theme_palette_lcars_blue_name
    "metro" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_name", "Windows Phone Metro")
    "metro_zune" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_zune_name", "Metro Zune Orange")
    "metro_magenta" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_magenta_name", "Metro Magenta")
    "aero" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_name", "Frutiger Aero")
    "navy" -> UiComponentsR.string.settings_theme_palette_navy_name
    "paper" -> UiComponentsR.string.settings_theme_palette_paper_name
    "deco" -> UiComponentsR.string.settings_theme_palette_deco_name
    "noir" -> ViewerResourceBridge.stringResByName("settings_theme_palette_noir_name", "Neo-Noir Neon")
    "emerald" -> UiComponentsR.string.settings_theme_palette_emerald_name
    "amber" -> UiComponentsR.string.settings_theme_palette_amber_name
    "crimson" -> UiComponentsR.string.settings_theme_palette_crimson_name
    "nouveau" -> ViewerResourceBridge.stringResByName("settings_theme_palette_nouveau_name", "Art Nouveau")
    "aurora" -> UiComponentsR.string.settings_theme_palette_aurora_name
    "burgundy" -> UiComponentsR.string.settings_theme_palette_burgundy_name
    "calm" -> UiComponentsR.string.settings_theme_palette_calm_name
    "charcoal" -> UiComponentsR.string.settings_theme_palette_charcoal_name
    "deep" -> UiComponentsR.string.settings_theme_palette_deep_name
    "forest" -> UiComponentsR.string.settings_theme_palette_forest_name
    "rose" -> UiComponentsR.string.settings_theme_palette_rose_name
    "royalb" -> UiComponentsR.string.settings_theme_palette_royalb_name
    "royals" -> UiComponentsR.string.settings_theme_palette_royals_name
    "slatec" -> UiComponentsR.string.settings_theme_palette_slatec_name
    "slateg" -> UiComponentsR.string.settings_theme_palette_slateg_name
    "solarpunk" -> UiComponentsR.string.settings_theme_palette_solarpunk_name
    "cobalt" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cobalt_name", "Linkpoint Cobalt")
    "gold" -> ViewerResourceBridge.stringResByName("settings_theme_palette_gold_name", "Linkpoint Gold")
    "lcars_tng" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_tng_name", "LCARS — TNG")
    "metro_cyan" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_cyan_name", "Metro Cyan")
    "stargate_atlantis" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_atlantis_name", "Stargate Atlantis")
    "stargate_sg1" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_sg1_name", "Stargate SG-1")
    "material_design" -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_design_name", "Material Design 3")
    "material_design_dark" -> UiComponentsR.string.settings_theme_palette_material_design_dark_name
    "liquid_glass" -> UiComponentsR.string.settings_theme_palette_liquid_glass_name
    "liquid_glass_dark" -> UiComponentsR.string.settings_theme_palette_liquid_glass_dark_name
    "cyberv" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cyberv_name", "Cyber Violet")
    "phosphor" -> UiComponentsR.string.settings_theme_palette_phosphor_name
    "obsidian_copper" -> UiComponentsR.string.settings_theme_palette_obsidian_copper_name
    "celestial" -> UiComponentsR.string.settings_theme_palette_celestial_name
    "frost" -> UiComponentsR.string.settings_theme_palette_frost_name
    "parchment" -> UiComponentsR.string.settings_theme_palette_parchment_name
    "pipboy_blue" -> UiComponentsR.string.settings_theme_palette_pipboy_blue_name
    "pipboy_white" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_white_name", "Pip-Boy Monochrome")
    "synthwave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_synthwave_name", "Synthwave Arcade")
    "cyber_ice" -> UiComponentsR.string.settings_theme_palette_cyber_ice_name
    "lcars_picard" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_picard_name", "LCARS — Picard")
    "stargate_destiny" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_destiny_name", "Stargate Destiny")
    "pipboy_manual" -> UiComponentsR.string.settings_theme_palette_pipboy_manual_name
    "liquid_sky" -> UiComponentsR.string.settings_theme_palette_liquid_sky_name
    "winamp_classic" -> UiComponentsR.string.settings_theme_palette_winamp_classic_name
    "aero_aurora" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_aurora_name", "Aero Aurora Glass")
    "xmb_wave" -> UiComponentsR.string.settings_theme_palette_xmb_wave_name
    "win95_classic" -> UiComponentsR.string.settings_theme_palette_win95_classic_name
    "aqua_pinstripe" -> UiComponentsR.string.settings_theme_palette_aqua_pinstripe_name
    Palettes.MATERIAL_YOU_KEY -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_you_name", "Material You")
    else -> null
}

@StringRes
fun PaletteDef.localizedNoteResOrNull(): Int? = when (key) {
    "ink" -> UiComponentsR.string.settings_theme_palette_ink_note
    "pipboy_green" -> UiComponentsR.string.settings_theme_palette_pipboy_green_note
    "pipboy_amber" -> UiComponentsR.string.settings_theme_palette_pipboy_amber_note
    "vaporwave" -> UiComponentsR.string.settings_theme_palette_vaporwave_note
    "retro_os" -> UiComponentsR.string.settings_theme_palette_retro_os_note
    "cassette" -> UiComponentsR.string.settings_theme_palette_cassette_note
    "bauhaus" -> UiComponentsR.string.settings_theme_palette_bauhaus_note
    "midcentury" -> UiComponentsR.string.settings_theme_palette_midcentury_note
    "vaulttec" -> UiComponentsR.string.settings_theme_palette_vaulttec_note
    "lcars" -> UiComponentsR.string.settings_theme_palette_lcars_note
    "lcars_blue" -> UiComponentsR.string.settings_theme_palette_lcars_blue_note
    "metro" -> UiComponentsR.string.settings_theme_palette_metro_note
    "metro_zune" -> UiComponentsR.string.settings_theme_palette_metro_zune_note
    "metro_magenta" -> UiComponentsR.string.settings_theme_palette_metro_magenta_note
    "aero" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_note", "frutiger-aero, sky and nature, light-first")
    "navy" -> UiComponentsR.string.settings_theme_palette_navy_note
    "paper" -> UiComponentsR.string.settings_theme_palette_paper_note
    "deco" -> UiComponentsR.string.settings_theme_palette_deco_note
    "noir" -> UiComponentsR.string.settings_theme_palette_noir_note
    "emerald" -> UiComponentsR.string.settings_theme_palette_emerald_note
    "amber" -> UiComponentsR.string.settings_theme_palette_amber_note
    "crimson" -> UiComponentsR.string.settings_theme_palette_crimson_note
    "nouveau" -> UiComponentsR.string.settings_theme_palette_nouveau_note
    "aurora" -> UiComponentsR.string.settings_theme_palette_aurora_note
    "burgundy" -> UiComponentsR.string.settings_theme_palette_burgundy_note
    "calm" -> UiComponentsR.string.settings_theme_palette_calm_note
    "charcoal" -> UiComponentsR.string.settings_theme_palette_charcoal_note
    "deep" -> UiComponentsR.string.settings_theme_palette_deep_note
    "forest" -> UiComponentsR.string.settings_theme_palette_forest_note
    "rose" -> UiComponentsR.string.settings_theme_palette_rose_note
    "royalb" -> UiComponentsR.string.settings_theme_palette_royalb_note
    "royals" -> UiComponentsR.string.settings_theme_palette_royals_note
    "slatec" -> UiComponentsR.string.settings_theme_palette_slatec_note
    "slateg" -> UiComponentsR.string.settings_theme_palette_slateg_note
    "solarpunk" -> UiComponentsR.string.settings_theme_palette_solarpunk_note
    "cobalt" -> UiComponentsR.string.settings_theme_palette_cobalt_note
    "gold" -> UiComponentsR.string.settings_theme_palette_gold_note
    "lcars_tng" -> UiComponentsR.string.settings_theme_palette_lcars_tng_note
    "metro_cyan" -> UiComponentsR.string.settings_theme_palette_metro_cyan_note
    "stargate_atlantis" -> UiComponentsR.string.settings_theme_palette_stargate_atlantis_note
    "stargate_sg1" -> UiComponentsR.string.settings_theme_palette_stargate_sg1_note
    "material_design" -> UiComponentsR.string.settings_theme_palette_material_design_note
    "material_design_dark" -> UiComponentsR.string.settings_theme_palette_material_design_dark_note
    "liquid_glass" -> UiComponentsR.string.settings_theme_palette_liquid_glass_note
    "liquid_glass_dark" -> UiComponentsR.string.settings_theme_palette_liquid_glass_dark_note
    "cyberv" -> UiComponentsR.string.settings_theme_palette_cyberv_note
    "phosphor" -> UiComponentsR.string.settings_theme_palette_phosphor_note
    "obsidian_copper" -> UiComponentsR.string.settings_theme_palette_obsidian_copper_note
    "celestial" -> UiComponentsR.string.settings_theme_palette_celestial_note
    "frost" -> UiComponentsR.string.settings_theme_palette_frost_note
    "parchment" -> UiComponentsR.string.settings_theme_palette_parchment_note
    "pipboy_blue" -> UiComponentsR.string.settings_theme_palette_pipboy_blue_note
    "pipboy_white" -> UiComponentsR.string.settings_theme_palette_pipboy_white_note
    "synthwave" -> UiComponentsR.string.settings_theme_palette_synthwave_note
    "cyber_ice" -> UiComponentsR.string.settings_theme_palette_cyber_ice_note
    "lcars_picard" -> UiComponentsR.string.settings_theme_palette_lcars_picard_note
    "stargate_destiny" -> UiComponentsR.string.settings_theme_palette_stargate_destiny_note
    "pipboy_manual" -> UiComponentsR.string.settings_theme_palette_pipboy_manual_note
    "liquid_sky" -> UiComponentsR.string.settings_theme_palette_liquid_sky_note
    "winamp_classic" -> UiComponentsR.string.settings_theme_palette_winamp_classic_note
    "aero_aurora" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_aurora_note", "aero-aurora, luminous Vista/7 aurora cyan and spring-leaf highlights over midnight glass")
    "xmb_wave" -> UiComponentsR.string.settings_theme_palette_xmb_wave_note
    "win95_classic" -> UiComponentsR.string.settings_theme_palette_win95_classic_note
    "aqua_pinstripe" -> UiComponentsR.string.settings_theme_palette_aqua_pinstripe_note
    Palettes.MATERIAL_YOU_KEY -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_you_note", "Dynamic wallpaper colors following system dark mode")
    else -> null
}

@StringRes
fun FeaturedDesignCombo.localizedLabelResOrNull(): Int? = labelRes ?: when (id) {
    "terminal_ink" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_TERMINAL_INK_LABEL)
    "cyberpunk_vaporwave" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_CYBERPUNK_VAPORWAVE_LABEL)
    "liquid_glass_light" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_LIQUID_GLASS_LIGHT_LABEL)
    "pipboy_3000" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_3000_LABEL)
    "mojave_amber" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_MOJAVE_AMBER_LABEL)
    "pipboy_vault_blue" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_VAULT_BLUE_LABEL)
    "pipboy_monochrome" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_MONOCHROME_LABEL)
    "pipboy_field_manual" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_FIELD_MANUAL_LABEL)
    "metro_zune_hd" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_METRO_ZUNE_HD_LABEL)
    "winamp_classic_combo" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_WINAMP_CLASSIC_COMBO_LABEL)
    "win95_desktop" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_WIN95_DESKTOP_LABEL)
    "frutiger_aero_glass" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_FRUTIGER_AERO_GLASS_LABEL)
    "psp_xmb_wave" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PSP_XMB_WAVE_LABEL)
    "mac_aqua_gel" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_MAC_AQUA_GEL_LABEL)
    "stargate_atlantis" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_STARGATE_ATLANTIS_LABEL)
    "m3_material_you" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_MATERIAL_YOU_LABEL)
    "m3_expressive_dark" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_M3_EXPRESSIVE_DARK_LABEL)
    "lcars_tng" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_LCARS_TNG_LABEL)
    "art_deco_gold" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_ART_DECO_GOLD_LABEL)
    "skeuomorph_cassette" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_SKEUOMORPH_CASSETTE_LABEL)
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
