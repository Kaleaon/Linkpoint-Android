package app.linkpoint.viewer.theme

import androidx.annotation.StringRes
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

/**
 * Semantic header layout style from linkpoint-design `layouts.js`.
 */
enum class HeadStyle {
    STACK,
    SWEEP,
    PIVOT,
    RULE,
    EDITORIAL,
    TITLEBAR,
}

/**
 * Semantic card & panel treatment from linkpoint-design `layouts.js` / `look.js`.
 */
enum class CardStyle {
    BOX,
    CRT,
    FLAT,
    SOFT,
    BEVEL,
    GLOSS,
    FROSTED,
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
 * Corner geometry profile from linkpoint-design `layout-schema.v3.json`.
 */
enum class CornerProfile(val label: String, @param:StringRes val labelRes: Int) {
    SHARP("Sharp", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CORNER_PROFILE_SHARP)),
    ROUNDED("Rounded", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CORNER_PROFILE_ROUNDED)),
    PILLED("Pilled", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CORNER_PROFILE_PILLED)),
}

/**
 * Spacing density tier from linkpoint-design `layout-schema.v3.json`.
 */
enum class DensityProfile(val label: String, @param:StringRes val labelRes: Int) {
    COMPACT("Compact", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_DENSITY_PROFILE_COMPACT)),
    STANDARD("Standard", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_DENSITY_PROFILE_STANDARD)),
    COMFORTABLE("Comfortable", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_DENSITY_PROFILE_COMFORTABLE)),
}

/**
 * Explicit four-corner navigation indicator radius contract from linkpoint-design schema v4
 * (`navIndicatorRadiusDp`), preserving asymmetric indicators such as LCARS (`0, 999, 999, 0`).
 */
@Immutable
data class NavIndicatorRadius(
    val topStart: Dp,
    val topEnd: Dp,
    val bottomEnd: Dp,
    val bottomStart: Dp,
) {
    constructor(all: Dp) : this(
        topStart = all,
        topEnd = all,
        bottomEnd = all,
        bottomStart = all,
    )

    val isZero: Boolean
        get() = topStart == 0.dp && topEnd == 0.dp && bottomEnd == 0.dp && bottomStart == 0.dp
}

/**
 * Floater and panel shadow policy from linkpoint-design `layout-schema.v3.json`.
 */
enum class ShadowPolicy(val label: String, @param:StringRes val labelRes: Int) {
    NONE("None", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_SHADOW_POLICY_NONE)),
    BEVEL("Bevel", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_SHADOW_POLICY_BEVEL)),
    ELEVATED("Elevated", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_SHADOW_POLICY_ELEVATED)),
}

/**
 * Desktop floating Camera HUD geometry and shadow tokens matching
 * `adaptation.desktopAdaptation.cameraHud` in `linkpoint-design/docs/layout-schema.v3.json`.
 */
@Immutable
data class DesktopCameraHudTokens(
    val panelRadius: Dp,
    val buttonRadius: Dp,
    val shadow: ShadowPolicy,
) {
    companion object {
        /**
         * Derives pack-consistent default [DesktopCameraHudTokens] from a layout pack's
         * corner geometry and shadow policy.
         */
        fun defaultFor(
            cornerSmall: Dp,
            cornerMedium: Dp,
            cornerProfile: CornerProfile,
            shadowPolicy: ShadowPolicy,
        ): DesktopCameraHudTokens {
            val collapseToZero = (cornerProfile == CornerProfile.SHARP && (cornerSmall == 0.dp || cornerMedium == 0.dp)) ||
                (cornerSmall == 0.dp && cornerMedium == 0.dp)
            return DesktopCameraHudTokens(
                panelRadius = when {
                    collapseToZero -> 0.dp
                    cornerProfile == CornerProfile.SHARP -> cornerMedium.coerceIn(2.dp, 16.dp)
                    else -> cornerMedium.coerceIn(4.dp, 16.dp)
                },
                buttonRadius = if (collapseToZero) 0.dp else cornerSmall.coerceIn(2.dp, 12.dp),
                shadow = shadowPolicy,
            )
        }
    }
}

/**
 * Canonical Stargate Command chevron geometry, top-center tactical notch metrics, header
 * compaction breakpoints, and desktop menu telemetry breakpoints generated from
 * `canonical-tokens.json`.
 */
@Immutable
data class StargateTelemetryTokens(
    val chevronCount: Int,
    val chevronNarrowWidthThreshold: Dp,
    val chevronFullPreferredGap: Dp,
    val chevronNarrowMinGap: Dp,
    val chevronNarrowMaxGap: Dp,
    val chevronTipMaxWidthRatio: Float,
    val chevronTipMaxHeightRatio: Float,
    val chevronMaxTip: Dp,
    val chevronMinStripHeight: Dp,
    val chevronAccentPreferredGap: Dp,
    val chevronAccentMaxTip: Dp,
    val chevronAccentTipMaxWidthRatio: Float,
    val notchCount: Int,
    val notchMinSurfaceWidth: Dp,
    val notchMinSurfaceHeight: Dp,
    val notchWidth: Dp,
    val notchHeight: Dp,
    val notchGap: Dp,
    val notchTipInset: Dp,
    val notchCenterAlpha: Float,
    val notchSideAlpha: Float,
    val headerCompactInlineMinWidth: Dp,
    val headerCompactInlineWideWidth: Dp,
    val headerCompactInlineStripWideWidth: Dp,
    val headerCompactInlineStripCompactWidth: Dp,
    val headerCompactInlineStripHeight: Dp,
    val headerCompactInlineReadoutMaxWidth: Dp,
    val headerCompactHairlineStripMaxWidth: Dp,
    val headerCompactHairlineStripHeight: Dp,
    val headerFullStripMaxWidth: Dp,
    val headerFullStripHeight: Dp,
    val desktopMenuStripWideWidth: Dp,
    val desktopMenuReadoutBreakpoint: Dp,
    val desktopMenuMediumBreakpoint: Dp,
    val desktopMenuStripMinBreakpoint: Dp,
    val desktopMenuStripMediumWidth: Dp,
    val desktopMenuStripCompactWidth: Dp,
    val desktopMenuReadoutMaxWidth: Dp,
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
    val navIndicatorRadius: NavIndicatorRadius = NavIndicatorRadius(cornerSmall),
    val borderWidth: Dp,
    val useVoidBackground: Boolean,
    val uppercaseHeaders: Boolean,
    val displayFontFamily: FontFamily,
    val bodyFontFamily: FontFamily,
    val spacingUnit: Dp,
    val headerLetterSpacing: Float,
    val cornerProfile: CornerProfile = CornerProfile.ROUNDED,
    val densityProfile: DensityProfile = DensityProfile.STANDARD,
    val motionProfile: MotionProfile = MotionProfile.STANDARD,
    val shadowPolicy: ShadowPolicy = ShadowPolicy.ELEVATED,
    val sliderTrackStyle: SliderTrackStyle = SliderTrackStyle.ROUNDED,
    val look: LayoutLook,
    val desktopAdaptation: DesktopAdaptation = DesktopAdaptation.DEFAULT,
    val cameraHud: DesktopCameraHudTokens = DesktopCameraHudTokens.defaultFor(
        cornerSmall = cornerSmall,
        cornerMedium = cornerMedium,
        cornerProfile = cornerProfile,
        shadowPolicy = shadowPolicy,
    ),
    val stargateTelemetry: StargateTelemetryTokens? = null,
) {
    /** True when this layout pack defines a sharp corner profile (e.g. Metro, Windows 95, Winamp). */
    val isSharpCorners: Boolean
        get() = cornerProfile == CornerProfile.SHARP ||
            (cornerSmall == 0.dp && cornerMedium == 0.dp && cornerLarge == 0.dp)

    /** True when overlays collapse to strict 0dp corners (sharp profile with zero small or medium corner tokens). */
    val collapsesToZeroCornerRadius: Boolean
        get() = isSharpCorners && (cornerSmall == 0.dp || cornerMedium == 0.dp)

    /**
     * Pack-aware monospace font family for telemetry overlays, script editors, and debug consoles.
     * Resolves to [PackFontRegistry.SHARE_TECH_MONO] for Pip-Boy, [PackFontRegistry.JETBRAINS_MONO]
     * for Terminal/Cyberpunk/Winamp, and [PackFontRegistry.MONOSPACE] for all other packs.
     */
    val monoFontFamily: FontFamily
        get() = when {
            bodyFontFamily == PackFontRegistry.SHARE_TECH_MONO ||
                displayFontFamily == PackFontRegistry.SHARE_TECH_MONO -> PackFontRegistry.SHARE_TECH_MONO

            bodyFontFamily == PackFontRegistry.JETBRAINS_MONO ||
                displayFontFamily == PackFontRegistry.JETBRAINS_MONO -> PackFontRegistry.JETBRAINS_MONO

            else -> PackFontRegistry.MONOSPACE
        }

    /**
     * Typed chamfer geometry policy derived from [look] and [key]:
     * [ChamferMode.ASYMMETRIC_TWO_CORNER] for [LayoutPacks.CYBERPUNK],
     * [ChamferMode.SYMMETRIC_FOUR_CORNER] for other [CardStyle.CHAMFER] packs such as
     * [LayoutPacks.STARGATE], and [ChamferMode.NONE] for all other packs.
     */
    val chamferMode: ChamferMode
        get() = when {
            look.card != CardStyle.CHAMFER -> ChamferMode.NONE
            key == LayoutPacks.CYBERPUNK.key -> ChamferMode.ASYMMETRIC_TWO_CORNER
            else -> ChamferMode.SYMMETRIC_FOUR_CORNER
        }

    /** Bottom-anchored or inspector sheet shape; emits cut corners on chamfer packs and collapses to 0dp on zero-radius sharp packs. */
    fun topSheetShape(): CornerBasedShape = when {
        chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> CutCornerShape(
            topStart = 0.dp,
            topEnd = cornerLarge.coerceAtLeast(8.dp),
            bottomEnd = 0.dp,
            bottomStart = cornerSmall.coerceAtLeast(4.dp),
        )

        chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER -> CutCornerShape(
            topStart = cornerLarge.coerceAtLeast(8.dp),
            topEnd = cornerLarge.coerceAtLeast(8.dp),
            bottomStart = cornerSmall.coerceAtLeast(4.dp),
            bottomEnd = cornerSmall.coerceAtLeast(4.dp),
        )

        collapsesToZeroCornerRadius -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(
            topStart = cornerLarge,
            topEnd = cornerLarge,
            bottomStart = cornerSmall,
            bottomEnd = cornerSmall,
        )
    }

    /** End-aligned slide-over drawer with LCARS asymmetric cap, chamfered, or rounded start edge; collapses to 0dp on zero-radius sharp packs. */
    fun startDockedDrawerShape(): CornerBasedShape = when {
        look.card == CardStyle.CAP -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 10.dp,
        )

        look.card == CardStyle.CHAMFER -> resolveLeadingEdgeChamferShape(
            chamferMode = chamferMode,
            cyberpunkCutSize = CYBERPUNK_CHAMFER_CUT_SIZE,
            symmetricCutSize = cornerMedium.coerceAtLeast(6.dp),
        )

        collapsesToZeroCornerRadius -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(
            topStart = cornerMedium,
            topEnd = 0.dp,
            bottomStart = cornerMedium,
            bottomEnd = 0.dp,
        )
    }

    /** Sheet drag handle shape: chamfered bar on chamfer packs, flat square bar on zero-radius sharp packs, micro-radius bar on sharp micro-radius packs, capsule pill otherwise. */
    fun dragHandleShape(): CornerBasedShape = when {
        look.card == CardStyle.CHAMFER -> resolveMicroChromeChamferShape(chamferMode)
        collapsesToZeroCornerRadius -> RoundedCornerShape(0.dp)
        isSharpCorners -> RoundedCornerShape(cornerSmall)
        else -> RoundedCornerShape(999.dp)
    }

    /** Floating desktop camera HUD control button shape driven by [cameraHud] tokens. */
    fun cameraHudButtonShape(): CornerBasedShape = when {
        chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER ->
            cyberpunkChamferShape(cameraHud.buttonRadius.coerceAtLeast(2.dp))

        chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER ->
            CutCornerShape(cameraHud.buttonRadius.coerceAtLeast(2.dp))

        collapsesToZeroCornerRadius || cameraHud.buttonRadius <= 0.dp -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(cameraHud.buttonRadius)
    }

    /** Floating desktop camera HUD control button shape driven by resolved [DesktopAdaptationCameraHudTokens]. */
    fun cameraHudButtonShape(cameraHudTokens: DesktopAdaptationCameraHudTokens): CornerBasedShape = when {
        chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER ->
            cyberpunkChamferShape(cameraHudTokens.buttonRadius.coerceAtLeast(2.dp))

        chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER ->
            CutCornerShape(cameraHudTokens.buttonRadius.coerceAtLeast(2.dp))

        collapsesToZeroCornerRadius || cameraHudTokens.buttonRadius <= 0.dp -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(cameraHudTokens.buttonRadius)
    }
}

/** Palette families per docs/NEW-VERSION-DESIGN.md §7. */
enum class PaletteFamily(val label: String, @param:StringRes val labelRes: Int) {
    ALL("All", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_ALL)),
    TERMINAL_NEON("Terminal & Neon", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_TERMINAL_NEON)),
    CONSOLE_AMBER("Console & Amber", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_CONSOLE_AMBER)),
    METAL_JEWEL("Metal & Jewel", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_METAL_JEWEL)),
    MODERN_DARK("Modern & Dark", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_MODERN_DARK)),
    DAYLIGHT("Daylight", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_DAYLIGHT)),
    DYNAMIC("Dynamic", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_DYNAMIC)),
}

/** Curated layout × palette pairing featured in Appearance Studio. */
@Immutable
data class FeaturedDesignCombo(
    val id: String,
    val label: String,
    val layoutKey: String,
    val paletteKey: String,
    @param:StringRes val labelRes: Int? = null,
)

/**
 * Palette families per docs/NEW-VERSION-DESIGN.md §7, following the design
 * repo's explicit FAMILIES table (palettes.js) for all 64 canonical palettes.
 */
fun PaletteDef.family(): PaletteFamily = when {
    isDynamicPalette() -> PaletteFamily.DYNAMIC

    else -> CanonicalPalettes.FAMILIES[key]
        ?: if (light) PaletteFamily.DAYLIGHT else PaletteFamily.METAL_JEWEL
}
