package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Structural navigation chrome for each of Linkpoint's orthogonal layout packs
 * (docs/NEW-VERSION-DESIGN.md §7: Geometry ⊥ colour).
 */
enum class NavChrome {
    /** Floating rounded glass/pill bottom dock (swaps to side rail on wide screens). */
    BOTTOM_DOCK,
    /** 1dp wireframe monospace terminal command bar (swaps to wireframe rail on wide screens). */
    BOTTOM_TERMINAL,
    /** Authentic LCARS split-frame elbow spine on a pure-black void. */
    LCARS_SPLIT_FRAME,
    /** Bold oversized flat header + horizontally scrollable Metro top pivot bar. */
    TOP_PIVOT,
    /** Persistent architectural left rail with crisp hairline vertical/horizontal rules. */
    LEFT_RAIL,
    /** Serif masthead top bar with editorial rules + ruled bottom index strip. */
    BOTTOM_EDITORIAL,
    /** Floating translucent canopy + glowing capsule dock tailored for 3D cockpit immersion. */
    ORBITAL_HUD,
    /** Ultra-slim spatial dock/rail with compact spacing to maximize 3D viewport space. */
    COMPACT_DOCK,
    /** Retro-futuristic Pip-Boy CRT wrist console with notched top tabs, monospace telemetry, and optional scanlines. */
    PIP_BOY,
    /** Stargate Command chevron console with 7-chevron telemetry strip and angular tactical framing. */
    STARGATE_COMMAND,
    /** Translucent floating Liquid Glass capsule dock with AGSL refractive shaders and frosted panels. */
    LIQUID_GLASS,
    /** Bold Material Design 3 Expressive geometry with high-contrast pill indicators and expressive typography. */
    M3_EXPRESSIVE,
    /** Classic Winamp beveled gunmetal player with sunken LED readout, live spectrum EQ, and transport dock. */
    WINAMP_CLASSIC,
    /** Authentic Windows 95/98 chiseled 3D beveled desktop chrome with titlebars and bottom Start taskbar. */
    WIN95_CLASSIC,
    /** Late-2000s Frutiger Aero glossy wet-glass panels, 48% specular horizon reflection, and glowing orb taskbar. */
    FRUTIGER_AERO,
    /** PlayStation PSP XMB minimalist cross-media bar floating over animated undulating silk wave ribbons. */
    PSP_XMB,
    /** Classic Mac OS X Aqua brushed pinstripe chrome, left traffic-light gel controls, and floating glass dock. */
    MAC_AQUA,
}

/** True when this layout pack utilizes frosted backdrop blur, refractive AGSL shaders, or animated glass atmosphere. */
fun NavChrome.supportsGlassEffects(): Boolean = this in setOf(
    NavChrome.LIQUID_GLASS,
    NavChrome.FRUTIGER_AERO,
    NavChrome.MAC_AQUA,
    NavChrome.ORBITAL_HUD,
    NavChrome.BOTTOM_DOCK,
    NavChrome.PSP_XMB,
)

/**
 * Semantic header layout style from linkpoint-design `layouts.js`.
 */
enum class HeadStyle {
    STACK,
    SWEEP,
    PIVOT,
    RULE,
    EDITORIAL,
}

/**
 * Semantic card & panel treatment from linkpoint-design `layouts.js` / `look.js`.
 */
enum class CardStyle {
    BOX,
    FLAT,
    SOFT,
    RULE,
    QUIET,
    CAP,
    TONAL,
    CHAMFER,
}

/**
 * Semantic segmented control / tab strip treatment from linkpoint-design `layouts.js` / `look.js`.
 */
enum class SegStyle {
    FILL,
    PIVOT,
    TEXT,
}

/**
 * Composable semantic look tokens attached to every [LayoutPack], matching `layouts.js`.
 * Drives card chrome, headers, segmented controls, chips, spacing, and reading measure
 * without duplicating per-screen `when (navChrome)` switches.
 */
@Immutable
data class LayoutLook(
    val head: HeadStyle,
    val card: CardStyle,
    val seg: SegStyle,
    val chips: Boolean,
    val gap: Dp,
    val measure: Dp? = null,
)

/**
 * Immutable structural geometry & typography contract for a layout pack.
 * Every layout pack pairs orthogonally with every Ktheme palette.
 */
@Immutable
data class LayoutPack(
    val key: String,
    val name: String,
    val subtitle: String,
    val navChrome: NavChrome,
    val cornerSmall: Dp,
    val cornerMedium: Dp,
    val cornerLarge: Dp,
    val borderWidth: Dp,
    val useVoidBackground: Boolean,
    val uppercaseHeaders: Boolean,
    val displayFontFamily: FontFamily,
    val bodyFontFamily: FontFamily,
    val spacingUnit: Dp,
    val headerLetterSpacing: Float,
    val look: LayoutLook,
) {
    /** True when this layout pack defines a strictly sharp 0dp corner profile (e.g. Metro, Windows 95). */
    val isSharpCorners: Boolean
        get() = cornerSmall == 0.dp && cornerMedium == 0.dp && cornerLarge == 0.dp

    /** Bottom-anchored or inspector sheet shape; collapses all four corners to 0dp on sharp packs. */
    fun topSheetShape(): RoundedCornerShape = if (isSharpCorners) {
        RoundedCornerShape(0.dp)
    } else {
        RoundedCornerShape(
            topStart = cornerLarge,
            topEnd = cornerLarge,
            bottomStart = cornerSmall,
            bottomEnd = cornerSmall,
        )
    }

    /** End-aligned slide-over drawer with rounded start edge; collapses to 0dp on sharp packs. */
    fun startDockedDrawerShape(): RoundedCornerShape = if (isSharpCorners) {
        RoundedCornerShape(0.dp)
    } else {
        RoundedCornerShape(
            topStart = cornerMedium,
            topEnd = 0.dp,
            bottomStart = cornerMedium,
            bottomEnd = 0.dp,
        )
    }

    /** Sheet drag handle shape: flat square bar on sharp 0dp packs, capsule pill otherwise. */
    fun dragHandleShape(): RoundedCornerShape = if (isSharpCorners) {
        RoundedCornerShape(0.dp)
    } else {
        RoundedCornerShape(999.dp)
    }
}

object LayoutPacks {
    val POLISHED = LayoutPack(
        key = "polished",
        name = "Polished / Glass",
        subtitle = "Rounded glass dock, soft surfaces, airy spacing",
        navChrome = NavChrome.BOTTOM_DOCK,
        cornerSmall = 10.dp,
        cornerMedium = 16.dp,
        cornerLarge = 22.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 12.dp,
        headerLetterSpacing = 0.25f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.SOFT,
            seg = SegStyle.FILL,
            chips = true,
            gap = 12.dp,
        ),
    )

    val TERMINAL = LayoutPack(
        key = "terminal",
        name = "Terminal",
        subtitle = "Sharp 2dp wireframes, monospace telemetry, command bar",
        navChrome = NavChrome.BOTTOM_TERMINAL,
        cornerSmall = 2.dp,
        cornerMedium = 2.dp,
        cornerLarge = 4.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.Monospace,
        bodyFontFamily = FontFamily.Monospace,
        spacingUnit = 8.dp,
        headerLetterSpacing = 1.2f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.BOX,
            seg = SegStyle.FILL,
            chips = true,
            gap = 9.dp,
        ),
    )

    val LCARS = LayoutPack(
        key = "lcars",
        name = "LCARS",
        subtitle = "LCARS split-frame elbow rail on pure-black void",
        navChrome = NavChrome.LCARS_SPLIT_FRAME,
        cornerSmall = 12.dp,
        cornerMedium = 20.dp,
        cornerLarge = 28.dp,
        borderWidth = 0.dp,
        useVoidBackground = true,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 8.dp,
        headerLetterSpacing = 1.5f,
        look = LayoutLook(
            head = HeadStyle.SWEEP,
            card = CardStyle.CAP,
            seg = SegStyle.FILL,
            chips = true,
            gap = 6.dp,
        ),
    )

    val METRO = LayoutPack(
        key = "metro",
        name = "Metro",
        subtitle = "Flat 0dp tiles, oversized typography, top pivot strip",
        navChrome = NavChrome.TOP_PIVOT,
        cornerSmall = 0.dp,
        cornerMedium = 0.dp,
        cornerLarge = 0.dp,
        borderWidth = 0.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 12.dp,
        headerLetterSpacing = -0.25f,
        look = LayoutLook(
            head = HeadStyle.PIVOT,
            card = CardStyle.FLAT,
            seg = SegStyle.PIVOT,
            chips = false,
            gap = 2.dp,
        ),
    )

    val RULE_RAIL = LayoutPack(
        key = "rule_rail",
        name = "Art Deco",
        subtitle = "Architectural side rail, fine hairline rules, crisp corners",
        navChrome = NavChrome.LEFT_RAIL,
        cornerSmall = 4.dp,
        cornerMedium = 6.dp,
        cornerLarge = 8.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 10.dp,
        headerLetterSpacing = 1.4f,
        look = LayoutLook(
            head = HeadStyle.RULE,
            card = CardStyle.RULE,
            seg = SegStyle.TEXT,
            chips = false,
            gap = 0.dp,
        ),
    )

    val PRESS = LayoutPack(
        key = "press",
        name = "Press",
        subtitle = "Editorial serif masthead, ink hairlines, ruled index bar",
        navChrome = NavChrome.BOTTOM_EDITORIAL,
        cornerSmall = 0.dp,
        cornerMedium = 2.dp,
        cornerLarge = 4.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.Serif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 12.dp,
        headerLetterSpacing = 0.4f,
        look = LayoutLook(
            head = HeadStyle.EDITORIAL,
            card = CardStyle.QUIET,
            seg = SegStyle.TEXT,
            chips = false,
            gap = 0.dp,
            measure = 520.dp,
        ),
    )

    val ORBITAL = LayoutPack(
        key = "orbital",
        name = "Orbital HUD",
        subtitle = "Floating translucent canopy, capsule chips, wide 3D viewport",
        navChrome = NavChrome.ORBITAL_HUD,
        cornerSmall = 14.dp,
        cornerMedium = 20.dp,
        cornerLarge = 26.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 10.dp,
        headerLetterSpacing = 1.0f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.SOFT,
            seg = SegStyle.FILL,
            chips = true,
            gap = 10.dp,
        ),
    )

    val COMPACT = LayoutPack(
        key = "compact",
        name = "Compact Dock",
        subtitle = "Ultra-slim spatial dock & rail, tight chrome, max world area",
        navChrome = NavChrome.COMPACT_DOCK,
        cornerSmall = 6.dp,
        cornerMedium = 10.dp,
        cornerLarge = 14.dp,
        borderWidth = 0.75.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 8.dp,
        headerLetterSpacing = 0.2f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.BOX,
            seg = SegStyle.FILL,
            chips = true,
            gap = 8.dp,
        ),
    )

    val PIP_BOY = LayoutPack(
        key = "pipboy",
        name = "Pip-Boy",
        subtitle = "CRT wrist console, notched tabs, scanlines & telemetry bar",
        navChrome = NavChrome.PIP_BOY,
        cornerSmall = 2.dp,
        cornerMedium = 3.dp,
        cornerLarge = 4.dp,
        borderWidth = 1.5.dp,
        useVoidBackground = false,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.Monospace,
        bodyFontFamily = FontFamily.Monospace,
        spacingUnit = 8.dp,
        headerLetterSpacing = 1.3f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.BOX,
            seg = SegStyle.FILL,
            chips = true,
            gap = 10.dp,
        ),
    )

    val STARGATE = LayoutPack(
        key = "stargate",
        name = "Stargate Command",
        subtitle = "7-chevron telemetry strip, angular frames & tactical dock",
        navChrome = NavChrome.STARGATE_COMMAND,
        cornerSmall = 4.dp,
        cornerMedium = 6.dp,
        cornerLarge = 10.dp,
        borderWidth = 1.25.dp,
        useVoidBackground = false,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 10.dp,
        headerLetterSpacing = 1.4f,
        look = LayoutLook(
            head = HeadStyle.SWEEP,
            card = CardStyle.CHAMFER,
            seg = SegStyle.FILL,
            chips = true,
            gap = 8.dp,
        ),
    )

    val LIQUID_GLASS = LayoutPack(
        key = "liquid_glass",
        name = "Liquid Glass",
        subtitle = "Frosted refractive AGSL glass capsules, specular rims & HUD lenses",
        navChrome = NavChrome.LIQUID_GLASS,
        cornerSmall = 16.dp,
        cornerMedium = 22.dp,
        cornerLarge = 28.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 12.dp,
        headerLetterSpacing = 0.15f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.SOFT,
            seg = SegStyle.FILL,
            chips = true,
            gap = 12.dp,
        ),
    )

    val M3_EXPRESSIVE = LayoutPack(
        key = "m3_expressive",
        name = "Material 3 Expressive",
        subtitle = "Bold pill indicators, expressive type & tactile M3 depth",
        navChrome = NavChrome.M3_EXPRESSIVE,
        cornerSmall = 12.dp,
        cornerMedium = 20.dp,
        cornerLarge = 28.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 12.dp,
        headerLetterSpacing = 0.1f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.TONAL,
            seg = SegStyle.FILL,
            chips = true,
            gap = 10.dp,
        ),
    )

    val WINAMP = LayoutPack(
        key = "winamp",
        name = "Winamp Classic",
        subtitle = "3D beveled gunmetal chassis, LED spectrum EQ & transport dock",
        navChrome = NavChrome.WINAMP_CLASSIC,
        cornerSmall = 0.dp,
        cornerMedium = 1.dp,
        cornerLarge = 2.dp,
        borderWidth = 1.5.dp,
        useVoidBackground = false,
        uppercaseHeaders = true,
        displayFontFamily = FontFamily.Monospace,
        bodyFontFamily = FontFamily.Monospace,
        spacingUnit = 8.dp,
        headerLetterSpacing = 1.1f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.BOX,
            seg = SegStyle.FILL,
            chips = true,
            gap = 8.dp,
        ),
    )

    val WIN95 = LayoutPack(
        key = "win95",
        name = "Windows 95",
        subtitle = "Chiseled 3D beveled frames, classic titlebars & Start taskbar",
        navChrome = NavChrome.WIN95_CLASSIC,
        cornerSmall = 0.dp,
        cornerMedium = 0.dp,
        cornerLarge = 0.dp,
        borderWidth = 1.5.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 8.dp,
        headerLetterSpacing = 0.0f,
        look = LayoutLook(
            head = HeadStyle.SWEEP,
            card = CardStyle.BOX,
            seg = SegStyle.FILL,
            chips = false,
            gap = 8.dp,
        ),
    )

    val FRUTIGER_AERO = LayoutPack(
        key = "frutiger_aero",
        name = "Frutiger Aero",
        subtitle = "Glossy wet-glass sheen, aurora glow & Vista/7 luminous dock",
        navChrome = NavChrome.FRUTIGER_AERO,
        cornerSmall = 10.dp,
        cornerMedium = 14.dp,
        cornerLarge = 18.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 10.dp,
        headerLetterSpacing = 0.2f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.SOFT,
            seg = SegStyle.FILL,
            chips = true,
            gap = 11.dp,
        ),
    )

    val PSP_XMB = LayoutPack(
        key = "psp_xmb",
        name = "PSP XMB",
        subtitle = "Cross-Media icon bar floating over animated silk wave ribbons",
        navChrome = NavChrome.PSP_XMB,
        cornerSmall = 8.dp,
        cornerMedium = 12.dp,
        cornerLarge = 16.dp,
        borderWidth = 0.75.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 10.dp,
        headerLetterSpacing = 0.45f,
        look = LayoutLook(
            head = HeadStyle.PIVOT,
            card = CardStyle.SOFT,
            seg = SegStyle.TEXT,
            chips = false,
            gap = 10.dp,
        ),
    )

    val MAC_AQUA = LayoutPack(
        key = "mac_aqua",
        name = "Mac OS Aqua",
        subtitle = "Brushed pinstripe chrome, traffic-light gels & floating glass dock",
        navChrome = NavChrome.MAC_AQUA,
        cornerSmall = 8.dp,
        cornerMedium = 12.dp,
        cornerLarge = 16.dp,
        borderWidth = 1.dp,
        useVoidBackground = false,
        uppercaseHeaders = false,
        displayFontFamily = FontFamily.SansSerif,
        bodyFontFamily = FontFamily.SansSerif,
        spacingUnit = 10.dp,
        headerLetterSpacing = 0.15f,
        look = LayoutLook(
            head = HeadStyle.STACK,
            card = CardStyle.SOFT,
            seg = SegStyle.FILL,
            chips = true,
            gap = 10.dp,
        ),
    )

    val ALL: List<LayoutPack> = listOf(
        POLISHED, TERMINAL, LCARS, METRO, RULE_RAIL, PRESS, ORBITAL, COMPACT,
        PIP_BOY, STARGATE, LIQUID_GLASS, M3_EXPRESSIVE,
        WINAMP, WIN95, FRUTIGER_AERO, PSP_XMB, MAC_AQUA,
    )
    val DEFAULT: LayoutPack = POLISHED

    /** Curated signature combinations from linkpoint-design and classic app skins for one-tap selection. */
    val FEATURED_COMBOS: List<FeaturedDesignCombo> = listOf(
        FeaturedDesignCombo("liquid_glass_light", "Liquid Glass", LIQUID_GLASS.key, "liquid_glass"),
        FeaturedDesignCombo("pipboy_3000", "Pip-Boy 3000", PIP_BOY.key, "pipboy_green"),
        FeaturedDesignCombo("mojave_amber", "Mojave Amber", PIP_BOY.key, "pipboy_amber"),
        FeaturedDesignCombo("metro_zune_hd", "Zune Metro", METRO.key, "metro_zune"),
        FeaturedDesignCombo("winamp_classic_combo", "Winamp 2.x", WINAMP.key, "winamp_classic"),
        FeaturedDesignCombo("win95_desktop", "Windows 95", WIN95.key, "win95_classic"),
        FeaturedDesignCombo("frutiger_aero_glass", "Frutiger Aero", FRUTIGER_AERO.key, "aero_aurora"),
        FeaturedDesignCombo("psp_xmb_wave", "PSP XMB", PSP_XMB.key, "xmb_wave"),
        FeaturedDesignCombo("mac_aqua_gel", "Mac OS Aqua", MAC_AQUA.key, "aqua_pinstripe"),
        FeaturedDesignCombo("stargate_atlantis", "Stargate Atlantis", STARGATE.key, "stargate_atlantis"),
        FeaturedDesignCombo("m3_expressive_dark", "M3 Expressive", M3_EXPRESSIVE.key, "material_design_dark"),
        FeaturedDesignCombo("lcars_tng", "LCARS TNG", LCARS.key, "lcars_tng"),
    )

    fun byKey(key: String?): LayoutPack = ALL.firstOrNull { it.key == key } ?: DEFAULT

    fun shapesFor(pack: LayoutPack): Shapes = Shapes(
        extraSmall = RoundedCornerShape(pack.cornerSmall),
        small = RoundedCornerShape(pack.cornerSmall),
        medium = RoundedCornerShape(pack.cornerMedium),
        large = RoundedCornerShape(pack.cornerLarge),
        extraLarge = RoundedCornerShape(pack.cornerLarge),
    )

    fun typographyFor(pack: LayoutPack): Typography {
        val base = Typography()
        val df = pack.displayFontFamily
        val bf = pack.bodyFontFamily
        val tracking = pack.headerLetterSpacing.sp
        val headlineWeight = when (pack.navChrome) {
            NavChrome.TOP_PIVOT, NavChrome.PSP_XMB -> FontWeight.Light
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.PIP_BOY,
            NavChrome.STARGATE_COMMAND,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            -> FontWeight.Bold
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.LIQUID_GLASS,
            NavChrome.FRUTIGER_AERO,
            NavChrome.MAC_AQUA,
            -> FontWeight.SemiBold
            else -> FontWeight.SemiBold
        }
        return Typography(
            displayLarge = base.displayLarge.copy(fontFamily = df, fontWeight = headlineWeight),
            displayMedium = base.displayMedium.copy(fontFamily = df, fontWeight = headlineWeight),
            displaySmall = base.displaySmall.copy(fontFamily = df, fontWeight = headlineWeight),
            headlineLarge = base.headlineLarge.copy(fontFamily = df, fontWeight = headlineWeight, letterSpacing = tracking),
            headlineMedium = base.headlineMedium.copy(fontFamily = df, fontWeight = headlineWeight, letterSpacing = tracking),
            headlineSmall = base.headlineSmall.copy(fontFamily = df, fontWeight = headlineWeight, letterSpacing = tracking),
            titleLarge = base.titleLarge.copy(fontFamily = df, fontWeight = FontWeight.SemiBold, letterSpacing = tracking),
            titleMedium = base.titleMedium.copy(fontFamily = df, fontWeight = FontWeight.SemiBold, letterSpacing = tracking),
            titleSmall = base.titleSmall.copy(fontFamily = df, fontWeight = FontWeight.SemiBold, letterSpacing = tracking),
            bodyLarge = base.bodyLarge.copy(fontFamily = bf),
            bodyMedium = base.bodyMedium.copy(fontFamily = bf),
            bodySmall = base.bodySmall.copy(fontFamily = bf),
            labelLarge = base.labelLarge.copy(fontFamily = df, fontWeight = FontWeight.SemiBold),
            labelMedium = base.labelMedium.copy(fontFamily = bf, fontWeight = FontWeight.Medium),
            labelSmall = base.labelSmall.copy(fontFamily = bf),
        )
    }
}

/** Palette families per docs/NEW-VERSION-DESIGN.md §7. */
enum class PaletteFamily(val label: String) {
    ALL("All"),
    TERMINAL_NEON("Terminal & Neon"),
    CONSOLE_AMBER("Console & Amber"),
    METAL_JEWEL("Metal & Jewel"),
    DAYLIGHT("Daylight"),
}

/** Curated layout × palette pairing featured in Appearance Studio. */
@Immutable
data class FeaturedDesignCombo(
    val id: String,
    val label: String,
    val layoutKey: String,
    val paletteKey: String,
)

/**
 * Palette families per docs/NEW-VERSION-DESIGN.md §7, following the design
 * repo's explicit FAMILIES table (palettes.js) — D220 + 5 classic app palettes
 * (TERMINAL 17 / CONSOLE 13 / METAL 13 / DAYLIGHT 13 = 56). Light keys fall through
 * to DAYLIGHT; anything unlisted defaults to METAL & JEWEL.
 */
fun PaletteDef.family(): PaletteFamily = when {
    light -> PaletteFamily.DAYLIGHT
    key in setOf(
        "ink", "metro", "noir", "aurora", "slatec", "cyberv", "phosphor",
        "metro_cyan", "metro_zune", "material_design_dark", "liquid_glass_dark",
        "pipboy_green", "pipboy_blue", "pipboy_white", "synthwave", "cyber_ice",
        "winamp_classic",
    ) -> PaletteFamily.TERMINAL_NEON
    key in setOf(
        "lcars", "amber", "crimson", "obsidian_copper", "lcars_tng",
        "stargate_atlantis", "stargate_sg1", "forest", "royalb",
        "pipboy_amber", "lcars_picard", "stargate_destiny", "aero_aurora",
    ) -> PaletteFamily.CONSOLE_AMBER
    else -> PaletteFamily.METAL_JEWEL
}
