package app.linkpoint.viewer.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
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
    LayoutPacks.SWISS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_swiss_name", "Swiss Grid")
    LayoutPacks.BRUTALIST.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_brutalist_name", "Brutalist")
    LayoutPacks.SKEUOMORPH.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_skeuomorph_name", "Skeuomorph")
    LayoutPacks.LCARS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_lcars_name", "LCARS")
    LayoutPacks.METRO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_metro_name", "Metro")
    LayoutPacks.FRUTIGER_AERO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_frutiger_aero_name", "Frutiger Aero")
    LayoutPacks.RULE_RAIL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_rule_rail_name", "Art Deco")
    LayoutPacks.PRESS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_press_name", "Press")
    LayoutPacks.LIQUID_GLASS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_liquid_glass_name", "Liquid Glass")
    LayoutPacks.M3_EXPRESSIVE.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_m3_expressive_name", "Material 3 Expressive")
    LayoutPacks.CYBERPUNK.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_cyberpunk_name", "Cyberpunk")
    LayoutPacks.POLISHED.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_polished_name", "Polished / Glass")
    LayoutPacks.ORBITAL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_orbital_name", "Orbital HUD")
    LayoutPacks.COMPACT.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_compact_name", "Compact Dock")
    LayoutPacks.STARGATE.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_stargate_name", "Stargate Command")
    LayoutPacks.WINAMP.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_winamp_name", "Winamp Classic")
    LayoutPacks.PSP_XMB.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_psp_xmb_name", "PSP XMB")
    LayoutPacks.MAC_AQUA.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_mac_aqua_name", "Mac OS Aqua")
    else -> null
}

@StringRes
fun LayoutPack.localizedSubtitleResOrNull(): Int? = when (key) {
    LayoutPacks.TERMINAL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_terminal_subtitle", "1dp wireframes, 4dp corners, monospace telemetry, command bar")
    LayoutPacks.PIP_BOY.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_pipboy_subtitle", "CRT wrist console, notched tabs, scanlines & telemetry bar")
    LayoutPacks.WIN95.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_win95_subtitle", "Chiseled 3D beveled frames, classic titlebars & Start taskbar")
    LayoutPacks.SWISS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_swiss_subtitle", "Strict left rail, zero corner radius, grotesque type & hairline rules")
    LayoutPacks.BRUTALIST.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_brutalist_subtitle", "Raw 1dp sharp grid, hard borders, mono display & exposed structure")
    LayoutPacks.SKEUOMORPH.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_skeuomorph_subtitle", "Soft tactile rounded chrome, filled segmented controls & physical depth")
    LayoutPacks.LCARS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_lcars_subtitle", "LCARS split-frame elbow rail on pure-black void")
    LayoutPacks.METRO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_metro_subtitle", "Flat 0dp tiles, oversized typography, top pivot strip")
    LayoutPacks.FRUTIGER_AERO.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_frutiger_aero_subtitle", "Glossy wet-glass sheen, aurora glow & Vista/7 luminous dock")
    LayoutPacks.RULE_RAIL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_rule_rail_subtitle", "Architectural side rail, fine hairline rules, sharp 0dp corners")
    LayoutPacks.PRESS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_press_subtitle", "Editorial serif body, ink hairlines, ruled index bar")
    LayoutPacks.LIQUID_GLASS.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_liquid_glass_subtitle", "Frosted refractive AGSL glass capsules, specular rims & HUD lenses")
    LayoutPacks.M3_EXPRESSIVE.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_m3_expressive_subtitle", "Bold pill indicators, expressive type & tactile M3 depth")
    LayoutPacks.CYBERPUNK.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_cyberpunk_subtitle", "Wireframe borders, chamfered cuts & HUD telemetry rail")
    LayoutPacks.POLISHED.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_polished_subtitle", "Rounded glass dock, soft surfaces, and airy comfortable spacing")
    LayoutPacks.ORBITAL.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_orbital_subtitle", "Floating translucent canopy, capsule chips, and wide 3D viewport")
    LayoutPacks.COMPACT.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_compact_subtitle", "Ultra-slim spatial dock and rail with tight chrome for maximum world area")
    LayoutPacks.STARGATE.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_stargate_subtitle", "7-chevron telemetry strip, angular chamfered frames, and tactical sweep dock")
    LayoutPacks.WINAMP.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_winamp_subtitle", "3D beveled audio chassis with compact monospaced readout and transport dock")
    LayoutPacks.PSP_XMB.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_psp_xmb_subtitle", "Cross-Media icon bar floating over serene wave ribbons with pivot headers")
    LayoutPacks.MAC_AQUA.key -> ViewerResourceBridge.stringResByName("settings_theme_pack_mac_aqua_subtitle", "Brushed pinstripe chrome, liquid-gel controls, and floating glass dock")
    else -> null
}

@StringRes
fun PaletteDef.localizedNameResOrNull(): Int? = when (key) {
    "ink" -> ViewerResourceBridge.stringResByName("settings_theme_palette_ink_name", "Ink Terminal")
    "pipboy_green" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_green_name", "Pip-Boy Phosphor")
    "pipboy_amber" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_amber_name", "Pip-Boy Amber")
    "vaporwave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_vaporwave_name", "Vaporwave")
    "retro_os" -> ViewerResourceBridge.stringResByName("settings_theme_palette_retro_os_name", "Retro OS")
    "cassette" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cassette_name", "Cassette Futurism")
    "bauhaus" -> ViewerResourceBridge.stringResByName("settings_theme_palette_bauhaus_name", "Bauhaus")
    "midcentury" -> ViewerResourceBridge.stringResByName("settings_theme_palette_midcentury_name", "Mid-Century")
    "vaulttec" -> ViewerResourceBridge.stringResByName("settings_theme_palette_vaulttec_name", "Vault-Tec")
    "lcars" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_name", "LCARS Amber")
    "lcars_blue" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_blue_name", "LCARS Okuda Blue")
    "metro" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_name", "Windows Phone Metro")
    "metro_zune" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_zune_name", "Metro Zune Orange")
    "metro_magenta" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_magenta_name", "Metro Magenta")
    "aero" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_name", "Frutiger Aero")
    "navy" -> ViewerResourceBridge.stringResByName("settings_theme_palette_navy_name", "Navy Gold")
    "paper" -> ViewerResourceBridge.stringResByName("settings_theme_palette_paper_name", "Paper & Ink")
    "deco" -> ViewerResourceBridge.stringResByName("settings_theme_palette_deco_name", "Art Deco")
    "noir" -> ViewerResourceBridge.stringResByName("settings_theme_palette_noir_name", "Neo-Noir Neon")
    "emerald" -> ViewerResourceBridge.stringResByName("settings_theme_palette_emerald_name", "Emerald Silver")
    "amber" -> ViewerResourceBridge.stringResByName("settings_theme_palette_amber_name", "Midnight Amber")
    "crimson" -> ViewerResourceBridge.stringResByName("settings_theme_palette_crimson_name", "Obsidian Crimson")
    "nouveau" -> ViewerResourceBridge.stringResByName("settings_theme_palette_nouveau_name", "Art Nouveau")
    "aurora" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aurora_name", "Aurora Glass Night")
    "burgundy" -> ViewerResourceBridge.stringResByName("settings_theme_palette_burgundy_name", "Burgundy Rose Gold")
    "calm" -> ViewerResourceBridge.stringResByName("settings_theme_palette_calm_name", "Calm Clinical")
    "charcoal" -> ViewerResourceBridge.stringResByName("settings_theme_palette_charcoal_name", "Charcoal Champagne")
    "deep" -> ViewerResourceBridge.stringResByName("settings_theme_palette_deep_name", "Deep Purple Platinum")
    "forest" -> ViewerResourceBridge.stringResByName("settings_theme_palette_forest_name", "Forest Copper")
    "rose" -> ViewerResourceBridge.stringResByName("settings_theme_palette_rose_name", "Rose Gold")
    "royalb" -> ViewerResourceBridge.stringResByName("settings_theme_palette_royalb_name", "Royal Bronze")
    "royals" -> ViewerResourceBridge.stringResByName("settings_theme_palette_royals_name", "Royal Silver")
    "slatec" -> ViewerResourceBridge.stringResByName("settings_theme_palette_slatec_name", "Slate Cyan")
    "slateg" -> ViewerResourceBridge.stringResByName("settings_theme_palette_slateg_name", "Slate Gunmetal")
    "solarpunk" -> ViewerResourceBridge.stringResByName("settings_theme_palette_solarpunk_name", "Solarpunk Civic")
    "cobalt" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cobalt_name", "Linkpoint Cobalt")
    "gold" -> ViewerResourceBridge.stringResByName("settings_theme_palette_gold_name", "Linkpoint Gold")
    "lcars_tng" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_tng_name", "LCARS — TNG")
    "metro_cyan" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_cyan_name", "Metro Cyan")
    "stargate_atlantis" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_atlantis_name", "Stargate Atlantis")
    "stargate_sg1" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_sg1_name", "Stargate SG-1")
    "material_design" -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_design_name", "Material Design 3")
    "material_design_dark" -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_design_dark_name", "Material Design 3 Dark")
    "liquid_glass" -> ViewerResourceBridge.stringResByName("settings_theme_palette_liquid_glass_name", "Liquid Glass")
    "liquid_glass_dark" -> ViewerResourceBridge.stringResByName("settings_theme_palette_liquid_glass_dark_name", "Liquid Glass Dark")
    "cyberv" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cyberv_name", "Cyber Violet")
    "phosphor" -> ViewerResourceBridge.stringResByName("settings_theme_palette_phosphor_name", "Phosphor Matrix")
    "obsidian_copper" -> ViewerResourceBridge.stringResByName("settings_theme_palette_obsidian_copper_name", "Obsidian Copper")
    "celestial" -> ViewerResourceBridge.stringResByName("settings_theme_palette_celestial_name", "Celestial Sapphire")
    "frost" -> ViewerResourceBridge.stringResByName("settings_theme_palette_frost_name", "Nordic Frost")
    "parchment" -> ViewerResourceBridge.stringResByName("settings_theme_palette_parchment_name", "Parchment Warm")
    "pipboy_blue" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_blue_name", "Pip-Boy Vault Blue")
    "pipboy_white" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_white_name", "Pip-Boy Monochrome")
    "synthwave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_synthwave_name", "Synthwave Arcade")
    "cyber_ice" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cyber_ice_name", "Cyber Ice")
    "lcars_picard" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_picard_name", "LCARS — Picard")
    "stargate_destiny" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_destiny_name", "Stargate Destiny")
    "pipboy_manual" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_manual_name", "Pip-Boy Field Manual")
    "liquid_sky" -> ViewerResourceBridge.stringResByName("settings_theme_palette_liquid_sky_name", "Liquid Sky Daylight")
    "winamp_classic" -> ViewerResourceBridge.stringResByName("settings_theme_palette_winamp_classic_name", "Winamp Classic LED")
    "aero_aurora" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_aurora_name", "Aero Aurora Glass")
    "xmb_wave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_xmb_wave_name", "XMB Midnight Wave")
    "win95_classic" -> ViewerResourceBridge.stringResByName("settings_theme_palette_win95_classic_name", "Windows 95 Classic")
    "aqua_pinstripe" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aqua_pinstripe_name", "Mac OS Aqua Pinstripe")
    Palettes.MATERIAL_YOU_KEY -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_you_name", "Material You")
    else -> null
}

@StringRes
fun PaletteDef.localizedNoteResOrNull(): Int? = when (key) {
    "ink" -> ViewerResourceBridge.stringResByName("settings_theme_palette_ink_note", "ink-terminal-modern, phosphor green on near-black")
    "pipboy_green" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_green_note", "pipboy, wrist-terminal phosphor green on black-green")
    "pipboy_amber" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_amber_note", "pipboy-amber, wrist-terminal amber phosphor on black-brown")
    "vaporwave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_vaporwave_note", "vaporwave, sunset-grid pink and cyan on deep purple")
    "retro_os" -> ViewerResourceBridge.stringResByName("settings_theme_palette_retro_os_note", "retro-os, 1995 silver bevels and navy on teal")
    "cassette" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cassette_note", "cassette-futurism, cream panels, burnt orange, olive drab")
    "bauhaus" -> ViewerResourceBridge.stringResByName("settings_theme_palette_bauhaus_note", "bauhaus, primary red blue yellow on cream")
    "midcentury" -> ViewerResourceBridge.stringResByName("settings_theme_palette_midcentury_note", "mid-century, teal mustard and burnt orange on warm cream")
    "vaulttec" -> ViewerResourceBridge.stringResByName("settings_theme_palette_vaulttec_note", "vault-tec, vault blue and safety yellow")
    "lcars" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_note", "lcars, amber + mauve + lilac on pure black")
    "lcars_blue" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_blue_note", "lcars-blue, Okuda ice blue + pale purple + gold on pure black")
    "metro" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_note", "windows-phone-metro, flat single-accent cyan on pure black")
    "metro_zune" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_zune_note", "metro-zune, published WP7 Metro orange on pure black with neutral greys")
    "metro_magenta" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_magenta_note", "metro-magenta, Windows Phone magenta on pitch black")
    "aero" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_note", "frutiger-aero, sky and nature, light-first")
    "navy" -> ViewerResourceBridge.stringResByName("settings_theme_palette_navy_note", "navy-gold, metallic gold on navy")
    "paper" -> ViewerResourceBridge.stringResByName("settings_theme_palette_paper_note", "paper-ink, hueless, maximum legibility")
    "deco" -> ViewerResourceBridge.stringResByName("settings_theme_palette_deco_note", "art-deco, gold hairlines on ivory-black")
    "noir" -> ViewerResourceBridge.stringResByName("settings_theme_palette_noir_note", "neo-noir-neon, violet and cyan glow")
    "emerald" -> ViewerResourceBridge.stringResByName("settings_theme_palette_emerald_note", "emerald-silver, silver on deep emerald")
    "amber" -> ViewerResourceBridge.stringResByName("settings_theme_palette_amber_note", "midnight-amber, amber on midnight blue")
    "crimson" -> ViewerResourceBridge.stringResByName("settings_theme_palette_crimson_note", "obsidian-crimson, crimson on obsidian")
    "nouveau" -> ViewerResourceBridge.stringResByName("settings_theme_palette_nouveau_note", "art-nouveau, organic curves, botanical accents, and decorative linework with a warm natural palette")
    "aurora" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aurora_note", "aurora-glass-night, night-first glass aesthetic with aurora accents and disciplined blur")
    "burgundy" -> ViewerResourceBridge.stringResByName("settings_theme_palette_burgundy_note", "burgundy-rose-gold, rich burgundy with elegant rose gold metallic accents")
    "calm" -> ViewerResourceBridge.stringResByName("settings_theme_palette_calm_note", "calm-clinical, low-stress healthcare/admin palette with clear status readability")
    "charcoal" -> ViewerResourceBridge.stringResByName("settings_theme_palette_charcoal_note", "charcoal-champagne, sophisticated charcoal gray with warm champagne accents")
    "deep" -> ViewerResourceBridge.stringResByName("settings_theme_palette_deep_note", "deep-purple-platinum, deep purple background with luxurious platinum metallic accents")
    "forest" -> ViewerResourceBridge.stringResByName("settings_theme_palette_forest_note", "forest-copper, deep forest green with warm copper metallic accents")
    "rose" -> ViewerResourceBridge.stringResByName("settings_theme_palette_rose_note", "rose-gold, warm and elegant rose gold with burgundy undertones")
    "royalb" -> ViewerResourceBridge.stringResByName("settings_theme_palette_royalb_note", "royal-bronze, regal deep purple with luxurious bronze metallic accents")
    "royals" -> ViewerResourceBridge.stringResByName("settings_theme_palette_royals_note", "royal-silver, royal purple background with elegant silver metallic accents")
    "slatec" -> ViewerResourceBridge.stringResByName("settings_theme_palette_slatec_note", "slate-cyan, cool modern slate gray with vibrant cyan metallic accents")
    "slateg" -> ViewerResourceBridge.stringResByName("settings_theme_palette_slateg_note", "slate-gunmetal, industrial slate gray with gunmetal metallic accents")
    "solarpunk" -> ViewerResourceBridge.stringResByName("settings_theme_palette_solarpunk_note", "solarpunk-civic, optimistic civic palette with daylight greens and trust-building clarity")
    "cobalt" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cobalt_note", "linkpoint-cobalt, deep cobalt blue metallic on near-black")
    "gold" -> ViewerResourceBridge.stringResByName("settings_theme_palette_gold_note", "linkpoint-gold, metallic gold on deep navy obsidian")
    "lcars_tng" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_tng_note", "lcars-tng, canonical TNG Okuda palette on pure black")
    "metro_cyan" -> ViewerResourceBridge.stringResByName("settings_theme_palette_metro_cyan_note", "metro-cyan, vivid single-accent cyan tiles on pure black")
    "stargate_atlantis" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_atlantis_note", "stargate-atlantis, Atlantean blue glass and bronze")
    "stargate_sg1" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_sg1_note", "stargate-sg1, iris-bronze and event-horizon teal")
    "material_design" -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_design_note", "material-design, M3 baseline light scheme, seed #6750A4")
    "material_design_dark" -> ViewerResourceBridge.stringResByName("settings_theme_palette_material_design_dark_note", "material-design-dark, M3 baseline dark scheme, seed #6750A4")
    "liquid_glass" -> ViewerResourceBridge.stringResByName("settings_theme_palette_liquid_glass_note", "liquid-glass, Apple Liquid Glass light, HIG system colours")
    "liquid_glass_dark" -> ViewerResourceBridge.stringResByName("settings_theme_palette_liquid_glass_dark_note", "liquid-glass-dark, Apple Liquid Glass dark, HIG system colours")
    "cyberv" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cyberv_note", "cyber-violet, electric violet and cyan glow on deep obsidian-indigo")
    "phosphor" -> ViewerResourceBridge.stringResByName("settings_theme_palette_phosphor_note", "phosphor-matrix, bright lime CRT phosphor on dark forest-graphite")
    "obsidian_copper" -> ViewerResourceBridge.stringResByName("settings_theme_palette_obsidian_copper_note", "obsidian-copper, warm burnished copper and titanium on dark obsidian")
    "celestial" -> ViewerResourceBridge.stringResByName("settings_theme_palette_celestial_note", "celestial-sapphire, ice-blue and pale amethyst on midnight sapphire")
    "frost" -> ViewerResourceBridge.stringResByName("settings_theme_palette_frost_note", "nordic-frost, crisp glacial daylight surfaces with fjord cobalt and spruce")
    "parchment" -> ViewerResourceBridge.stringResByName("settings_theme_palette_parchment_note", "parchment-warm, archival linen paper with sepia ink and terracotta accents")
    "pipboy_blue" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_blue_note", "pipboy-blue, cool Vault cyan-blue CRT phosphor on dark slate")
    "pipboy_white" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_white_note", "pipboy-white, crisp P4 white-silver CRT phosphor on pure black")
    "synthwave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_synthwave_note", "synthwave, electric magenta and laser cyan on midnight outrun")
    "cyber_ice" -> ViewerResourceBridge.stringResByName("settings_theme_palette_cyber_ice_note", "cyber-ice, glacial neon cyan and frost mint on arctic obsidian")
    "lcars_picard" -> ViewerResourceBridge.stringResByName("settings_theme_palette_lcars_picard_note", "lcars-picard, warm Starfleet coral-gold and periwinkle on pure black")
    "stargate_destiny" -> ViewerResourceBridge.stringResByName("settings_theme_palette_stargate_destiny_note", "stargate-destiny, weathered Ancient hull bronze and starlight cyan")
    "pipboy_manual" -> ViewerResourceBridge.stringResByName("settings_theme_palette_pipboy_manual_note", "pipboy-manual, vintage technical blueprint cream with forest phosphor ink")
    "liquid_sky" -> ViewerResourceBridge.stringResByName("settings_theme_palette_liquid_sky_note", "liquid-sky, luminous translucent daylight azure on crisp alabaster")
    "winamp_classic" -> ViewerResourceBridge.stringResByName("settings_theme_palette_winamp_classic_note", "winamp-classic, brushed gunmetal bevels with iconic neon green LED readout and EQ peaks")
    "aero_aurora" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aero_aurora_note", "aero-aurora, luminous Vista/7 aurora cyan and spring-leaf highlights over midnight glass")
    "xmb_wave" -> ViewerResourceBridge.stringResByName("settings_theme_palette_xmb_wave_note", "xmb-wave, serene PlayStation obsidian-indigo silk waves with ice-cyan and violet luminance")
    "win95_classic" -> ViewerResourceBridge.stringResByName("settings_theme_palette_win95_classic_note", "win95-classic, authentic 3D beveled desktop silver, royal navy titlebar, and classic teal")
    "aqua_pinstripe" -> ViewerResourceBridge.stringResByName("settings_theme_palette_aqua_pinstripe_note", "aqua-pinstripe, OS X brushed porcelain pinstripe chrome with sapphire liquid-gel buttons")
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
