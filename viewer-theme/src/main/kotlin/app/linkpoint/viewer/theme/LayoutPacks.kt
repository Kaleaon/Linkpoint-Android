package app.linkpoint.viewer.theme

import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.R as ViewerThemeR

object LayoutPacks {
    // Build-time generated canonical layout packs from linkpoint-design (21)

    val POLISHED: LayoutPack = CanonicalLayoutPacks.POLISHED.copy(
        desktopAdaptation = POLISHED_DESKTOP_ADAPTATION,
    )

    val ORBITAL: LayoutPack = CanonicalLayoutPacks.ORBITAL.copy(
        desktopAdaptation = ORBITAL_DESKTOP_ADAPTATION,
    )

    val COMPACT: LayoutPack = CanonicalLayoutPacks.COMPACT.copy(
        desktopAdaptation = COMPACT_DESKTOP_ADAPTATION,
    )

    val STARGATE: LayoutPack = CanonicalLayoutPacks.STARGATE.copy(
        desktopAdaptation = STARGATE_DESKTOP_ADAPTATION,
    )

    val WINAMP: LayoutPack = CanonicalLayoutPacks.WINAMP.copy(
        desktopAdaptation = WINAMP_DESKTOP_ADAPTATION,
    )

    val PSP_XMB: LayoutPack = CanonicalLayoutPacks.PSP_XMB.copy(
        desktopAdaptation = PSP_XMB_DESKTOP_ADAPTATION,
    )

    val MAC_AQUA: LayoutPack = CanonicalLayoutPacks.MAC_AQUA.copy(
        desktopAdaptation = MAC_AQUA_DESKTOP_ADAPTATION,
    )

    val TERMINAL: LayoutPack = CanonicalLayoutPacks.TERMINAL.copy(
        desktopAdaptation = TERMINAL_DESKTOP_ADAPTATION,
    )

    val PIP_BOY: LayoutPack = CanonicalLayoutPacks.PIP_BOY.copy(
        desktopAdaptation = PIP_BOY_DESKTOP_ADAPTATION,
    )

    val SWISS: LayoutPack = CanonicalLayoutPacks.SWISS.copy(
        desktopAdaptation = SWISS_DESKTOP_ADAPTATION,
    )

    val BRUTALIST: LayoutPack = CanonicalLayoutPacks.BRUTALIST.copy(
        desktopAdaptation = BRUTALIST_DESKTOP_ADAPTATION,
    )

    val SKEUOMORPH: LayoutPack = CanonicalLayoutPacks.SKEUOMORPH.copy(
        desktopAdaptation = SKEUOMORPH_DESKTOP_ADAPTATION,
    )

    val LCARS: LayoutPack = CanonicalLayoutPacks.LCARS.copy(
        desktopAdaptation = LCARS_DESKTOP_ADAPTATION,
    )

    val METRO: LayoutPack = CanonicalLayoutPacks.METRO.copy(
        desktopAdaptation = METRO_DESKTOP_ADAPTATION,
    )

    val FRUTIGER_AERO: LayoutPack = CanonicalLayoutPacks.FRUTIGER_AERO.copy(
        desktopAdaptation = FRUTIGER_AERO_DESKTOP_ADAPTATION,
    )

    val RULE_RAIL: LayoutPack = CanonicalLayoutPacks.RULE_RAIL.copy(
        desktopAdaptation = ART_DECO_DESKTOP_ADAPTATION,
    )

    val PRESS: LayoutPack = CanonicalLayoutPacks.PRESS.copy(
        desktopAdaptation = PRESS_DESKTOP_ADAPTATION,
    )

    val LIQUID_GLASS: LayoutPack = CanonicalLayoutPacks.LIQUID_GLASS.copy(
        desktopAdaptation = LIQUID_GLASS_DESKTOP_ADAPTATION,
    )

    val M3_EXPRESSIVE: LayoutPack = CanonicalLayoutPacks.M3_EXPRESSIVE.copy(
        desktopAdaptation = M3_EXPRESSIVE_DESKTOP_ADAPTATION,
    )

    val CYBERPUNK: LayoutPack = CanonicalLayoutPacks.CYBERPUNK.copy(
        desktopAdaptation = CYBERPUNK_DESKTOP_ADAPTATION,
    )

    val WIN95: LayoutPack = CanonicalLayoutPacks.WIN95.copy(
        desktopAdaptation = WIN95_DESKTOP_ADAPTATION,
    )
    val RETRO_OS: LayoutPack = WIN95

    /** All 21 canonical layout packs from linkpoint-design. */
    val ALL: List<LayoutPack> = CanonicalLayoutPacks.ALL.map { pack ->
        when (pack.key) {
            POLISHED.key -> POLISHED
            ORBITAL.key -> ORBITAL
            COMPACT.key -> COMPACT
            STARGATE.key -> STARGATE
            WINAMP.key -> WINAMP
            PSP_XMB.key -> PSP_XMB
            MAC_AQUA.key -> MAC_AQUA
            TERMINAL.key -> TERMINAL
            PIP_BOY.key -> PIP_BOY
            SWISS.key -> SWISS
            BRUTALIST.key -> BRUTALIST
            SKEUOMORPH.key -> SKEUOMORPH
            LCARS.key -> LCARS
            METRO.key -> METRO
            FRUTIGER_AERO.key -> FRUTIGER_AERO
            RULE_RAIL.key -> RULE_RAIL
            PRESS.key -> PRESS
            LIQUID_GLASS.key -> LIQUID_GLASS
            M3_EXPRESSIVE.key -> M3_EXPRESSIVE
            CYBERPUNK.key -> CYBERPUNK
            WIN95.key -> WIN95
            else -> pack
        }
    }
    val DEFAULT: LayoutPack = M3_EXPRESSIVE

    /** Canonical layout keys sourced from linkpoint-design. */
    val CANONICAL_KEYS: Set<String> = CanonicalLayoutPacks.CANONICAL_KEYS

    /** Canonical key aliases (e.g. `art_deco` -> `rule_rail`, `modern_glass` -> `liquid_glass`, `material3` -> `m3_expressive`). */
    val ALIASES: Map<String, String> = CanonicalLayoutPacks.ALIASES

    private val byKeyMap: Map<String, LayoutPack> = ALL.associateBy { it.key }

    fun isCanonical(key: String?): Boolean {
        val resolved = resolveKey(key) ?: return false
        return resolved in CANONICAL_KEYS
    }

    /** Resolves a layout key or canonical alias to a registered Android layout key, or null if unknown. */
    fun resolveKey(key: String?): String? {
        val raw = key?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val mapped = ALIASES[raw] ?: raw
        return mapped.takeIf { byKeyMap.containsKey(it) }
    }

    /** Curated signature combinations from linkpoint-design and classic app skins for one-tap selection. */
    val FEATURED_COMBOS: List<FeaturedDesignCombo> = listOf(
        FeaturedDesignCombo(
            id = "m3_expressive_dark",
            label = "M3 Expressive",
            layoutKey = M3_EXPRESSIVE.key,
            paletteKey = "material_design_dark",
            labelRes = ViewerThemeR.string.settings_theme_combo_m3_expressive_dark_label,
        ),
        FeaturedDesignCombo(
            id = "terminal_ink",
            label = "Ink Terminal",
            layoutKey = TERMINAL.key,
            paletteKey = "ink",
            labelRes = ViewerThemeR.string.settings_theme_combo_terminal_ink_label,
        ),
        FeaturedDesignCombo(
            id = "cyberpunk_vaporwave",
            label = "Cyberpunk",
            layoutKey = CYBERPUNK.key,
            paletteKey = "vaporwave",
            labelRes = ViewerThemeR.string.settings_theme_combo_cyberpunk_vaporwave_label,
        ),
        FeaturedDesignCombo(
            id = "liquid_glass_light",
            label = "Liquid Glass",
            layoutKey = LIQUID_GLASS.key,
            paletteKey = "liquid_glass",
            labelRes = ViewerThemeR.string.settings_theme_combo_liquid_glass_light_label,
        ),
        FeaturedDesignCombo(
            id = "pipboy_3000",
            label = "Pip-Boy 3000",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_green",
            labelRes = ViewerThemeR.string.settings_theme_combo_pipboy_3000_label,
        ),
        FeaturedDesignCombo(
            id = "mojave_amber",
            label = "Mojave Amber",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_amber",
            labelRes = ViewerThemeR.string.settings_theme_combo_mojave_amber_label,
        ),
        FeaturedDesignCombo(
            id = "pipboy_vault_blue",
            label = "Vault Blue",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_blue",
            labelRes = ViewerThemeR.string.settings_theme_combo_pipboy_vault_blue_label,
        ),
        FeaturedDesignCombo(
            id = "pipboy_monochrome",
            label = "Monochrome",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_white",
            labelRes = ViewerThemeR.string.settings_theme_combo_pipboy_monochrome_label,
        ),
        FeaturedDesignCombo(
            id = "pipboy_field_manual",
            label = "Field Manual",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_manual",
            labelRes = ViewerThemeR.string.settings_theme_combo_pipboy_field_manual_label,
        ),
        FeaturedDesignCombo(
            id = "metro_zune_hd",
            label = "Zune Metro",
            layoutKey = METRO.key,
            paletteKey = "metro_zune",
            labelRes = ViewerThemeR.string.settings_theme_combo_metro_zune_hd_label,
        ),
        FeaturedDesignCombo(
            id = "winamp_classic_combo",
            label = "Winamp 2.x",
            layoutKey = WINAMP.key,
            paletteKey = "winamp_classic",
            labelRes = ViewerThemeR.string.settings_theme_combo_winamp_classic_combo_label,
        ),
        FeaturedDesignCombo(
            id = "win95_desktop",
            label = "Windows 95",
            layoutKey = WIN95.key,
            paletteKey = "win95_classic",
            labelRes = ViewerThemeR.string.settings_theme_combo_win95_desktop_label,
        ),
        FeaturedDesignCombo(
            id = "frutiger_aero_glass",
            label = "Frutiger Aero",
            layoutKey = FRUTIGER_AERO.key,
            paletteKey = "aero",
            labelRes = ViewerThemeR.string.settings_theme_combo_frutiger_aero_glass_label,
        ),
        FeaturedDesignCombo(
            id = "psp_xmb_wave",
            label = "PSP XMB",
            layoutKey = PSP_XMB.key,
            paletteKey = "xmb_wave",
            labelRes = ViewerThemeR.string.settings_theme_combo_psp_xmb_wave_label,
        ),
        FeaturedDesignCombo(
            id = "mac_aqua_gel",
            label = "Mac OS Aqua",
            layoutKey = MAC_AQUA.key,
            paletteKey = "aqua_pinstripe",
            labelRes = ViewerThemeR.string.settings_theme_combo_mac_aqua_gel_label,
        ),
        FeaturedDesignCombo(
            id = "stargate_atlantis",
            label = "Stargate Atlantis",
            layoutKey = STARGATE.key,
            paletteKey = "stargate_atlantis",
            labelRes = ViewerThemeR.string.settings_theme_combo_stargate_atlantis_label,
        ),
        FeaturedDesignCombo(
            id = "m3_material_you",
            label = "Material You",
            layoutKey = M3_EXPRESSIVE.key,
            paletteKey = Palettes.MATERIAL_YOU_KEY,
            labelRes = ViewerThemeR.string.settings_theme_combo_material_you_label,
        ),
        FeaturedDesignCombo(
            id = "lcars_tng",
            label = "LCARS TNG",
            layoutKey = LCARS.key,
            paletteKey = "lcars_tng",
            labelRes = ViewerThemeR.string.settings_theme_combo_lcars_tng_label,
        ),
        FeaturedDesignCombo(
            id = "art_deco_gold",
            label = "Art Deco",
            layoutKey = RULE_RAIL.key,
            paletteKey = "deco",
            labelRes = ViewerThemeR.string.settings_theme_combo_art_deco_gold_label,
        ),
        FeaturedDesignCombo(
            id = "skeuomorph_cassette",
            label = "Skeuomorph",
            layoutKey = SKEUOMORPH.key,
            paletteKey = "cassette",
            labelRes = ViewerThemeR.string.settings_theme_combo_skeuomorph_cassette_label,
        ),
    )

    fun byKey(key: String?): LayoutPack {
        val resolved = resolveKey(key)
        return (if (resolved != null) byKeyMap[resolved] else null) ?: DEFAULT
    }

    val M3_EXPRESSIVE_CORNER_EXTRA_SMALL: Dp = 4.dp
    val M3_EXPRESSIVE_CORNER_EXTRA_LARGE: Dp = 28.dp

    fun shapesFor(pack: LayoutPack): Shapes = layoutPackShapesFor(pack)

    /** Upper bound on `labelSmall` letter-spacing (sp) so compact badges and buttons never clip on 360dp viewports. */
    const val MAX_LABEL_SMALL_LETTER_SPACING: Float = 1.0f

    /** Expanded letter spacing (+0.09em, within +0.08em..+0.12em) for Dyslexia Reading Mode body text. */
    const val DYSLEXIA_LETTER_SPACING_EM: Float = 0.09f

    /** Minimum line-height multiplier (>= 1.5x) for Dyslexia Reading Mode body text. */
    const val DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER: Float = 1.55f

    /**
     * Applies Dyslexia Reading Mode overrides to a reading [TextStyle]: switches to the bundled
     * OFL Atkinson Hyperlegible Next typeface, expands letter spacing by [DYSLEXIA_LETTER_SPACING_EM]
     * relative to the style's font size, and ensures line height is at least
     * [DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER] times the font size.
     */
    fun applyDyslexiaReadingStyle(style: TextStyle): TextStyle = layoutPackApplyDyslexiaReadingStyle(style)

    fun typographyFor(
        pack: LayoutPack,
        largeTypeEnabled: Boolean = false,
        dyslexiaReadingModeEnabled: Boolean = false,
    ): Typography = layoutPackTypographyFor(
        pack = pack,
        largeTypeEnabled = largeTypeEnabled,
        dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
    )

    /**
     * Resolves the shared editorial masthead title style for [HeadStyle.EDITORIAL] chrome:
     * serif [LayoutPack.bodyFontFamily], [FontWeight.SemiBold], tight negative tracking (`-0.25.sp`),
     * and `1.12x` line height derived from the active [Typography.titleLarge] scale.
     */
    fun editorialMastheadTitleStyle(
        pack: LayoutPack,
        typography: Typography,
    ): TextStyle = layoutPackEditorialMastheadTitleStyle(pack = pack, typography = typography)

    /**
     * Resolves the shared editorial masthead subtitle style for [HeadStyle.EDITORIAL] chrome:
     * serif [LayoutPack.bodyFontFamily] with at least `1.5x` line height derived from the active
     * [Typography.labelSmall] scale.
     */
    fun editorialMastheadSubtitleStyle(
        pack: LayoutPack,
        typography: Typography,
    ): TextStyle = layoutPackEditorialMastheadSubtitleStyle(pack = pack, typography = typography)
}
