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
}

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
)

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
    )

    val ALL: List<LayoutPack> = listOf(POLISHED, TERMINAL, LCARS, METRO, RULE_RAIL, PRESS, ORBITAL, COMPACT)
    val DEFAULT: LayoutPack = POLISHED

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
            NavChrome.TOP_PIVOT -> FontWeight.Light
            NavChrome.LCARS_SPLIT_FRAME, NavChrome.BOTTOM_TERMINAL, NavChrome.ORBITAL_HUD -> FontWeight.Bold
            NavChrome.BOTTOM_EDITORIAL -> FontWeight.SemiBold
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

/**
 * Palette families per docs/NEW-VERSION-DESIGN.md §7, following the design
 * repo's explicit FAMILIES table (palettes.js) — D220 + s500 correction.
 * Sets list the keys present on Android (41 of the design's 51; the full
 * table is TERMINAL 16 / CONSOLE 12 / METAL 12 / DAYLIGHT 11). Light keys
 * fall through to DAYLIGHT; anything unlisted defaults to METAL & JEWEL.
 * The three pre-D220 corrections: forest + royalb are CONSOLE & AMBER and
 * slateg is METAL & JEWEL (the old sets had them the other way round).
 */
fun PaletteDef.family(): PaletteFamily = when {
    light -> PaletteFamily.DAYLIGHT
    key in setOf("ink", "metro", "noir", "aurora", "slatec", "cyberv", "phosphor", "metro_cyan", "metro_zune", "material_design_dark", "liquid_glass_dark") -> PaletteFamily.TERMINAL_NEON
    key in setOf("lcars", "amber", "crimson", "obsidian_copper", "lcars_tng", "stargate_atlantis", "stargate_sg1", "forest", "royalb") -> PaletteFamily.CONSOLE_AMBER
    else -> PaletteFamily.METAL_JEWEL
}
