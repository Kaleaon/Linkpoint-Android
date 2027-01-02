package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable

/**
 * Exhaustive resolved radar chrome profile shared across PeopleScreens, RadarFilterSortLogic,
 * RadarTopPivotChrome, and SoundRadarOverlay.
 */
@Immutable
data class RadarChromeProfile(
    val perimeterStyle: RadarPerimeterStyle,
    val soundRadarReticleStyle: SoundRadarReticleStyle,
    val crosshairStyle: RadarCrosshairStyle,
    val ringStyle: RadarRingStyle,
    val headingConeAlpha: Float,
    val headingConeCrtAlpha: Float = headingConeAlpha,
)

/**
 * Exhaustive outer perimeter chrome treatment for 3D viewport radial wheels (`WorldRadialPieMenu`
 * and `GamepadActionWheelOverlay`), resolved per [NavChrome] by
 * [LookResolver.radialHudChromeProfileFor].
 */
enum class RadialHudPerimeterStyle {
    CYBERPUNK_OCTAGON,
    PIP_BOY_SCOPE,
    STARGATE_CHEVRONS,
    ART_DECO_STEPPED,
    FRUTIGER_AERO_RIM,
    MAC_AQUA_PORCELAIN,
    STANDARD,
}

/**
 * Exhaustive focus ring shape policy for radial wheel slice targets, resolved per [NavChrome]
 * by [LookResolver.radialHudChromeProfileFor].
 */
enum class RadialHudSliceFocusRingPolicy {
    BUTTON_SHAPE,
    CIRCLE,
}

/**
 * Exhaustive mouselook center reticle geometry style for `WorldCenterReticleVisual`, resolved per
 * [NavChrome] by [LookResolver.radialHudChromeProfileFor].
 */
enum class RadialHudCenterReticleStyle {
    CYBERPUNK_OCTAGON,
    PIP_BOY_CROSSHAIR,
    STARGATE_TACTICAL,
    ART_DECO_DIAMOND,
    TERMINAL_CROSSHAIR,
    SHARP_BUTTON_BORDER,
    CIRCLE,
}

/**
 * Exhaustive resolved radial HUD chrome profile shared across 3D viewport radial overlays
 * (`WorldRadialPieMenu`, `GamepadActionWheelOverlay`, `WorldCenterReticleVisual`,
 * `VirtualTouchJoystick`, `StylusHoverReticleOverlay`, and `HudPrecisionLoupeOverlay`), resolved
 * strictly by [NavChrome] in [LookResolver.radialHudChromeProfileFor].
 */
@Immutable
data class RadialHudChromeProfile(
    val perimeterStyle: RadialHudPerimeterStyle,
    val sliceFocusRingPolicy: RadialHudSliceFocusRingPolicy,
    val centerReticleStyle: RadialHudCenterReticleStyle,
    val tightSliceLabelTracking: Boolean = false,
    val useOctagonGeometry: Boolean = false,
)

/**
 * Resolves an exhaustive [RadialHudChromeProfile] across all 21 [NavChrome] layout packs.
 *
 * - Octagon geometry ([RadialHudChromeProfile.useOctagonGeometry]) is gated strictly on
 *   [NavChrome.CYBERPUNK] so sibling chamfered packs such as [NavChrome.STARGATE_COMMAND] retain
 *   their circular/tactical geometry.
 * - All 10 non-Stargate `CornerProfile.SHARP` packs resolve
 *   [RadialHudSliceFocusRingPolicy.BUTTON_SHAPE] while [NavChrome.STARGATE_COMMAND] and all 10
 *   `ROUNDED`/`PILLED` packs retain [RadialHudSliceFocusRingPolicy.CIRCLE].
 * - [NavChrome.STARGATE_COMMAND] enables tight `0.sp` slice label tracking and tactical 7-chevron
 *   reticle alignment.
 */
fun resolveRadialHudChromeProfile(navChrome: NavChrome): RadialHudChromeProfile = when (navChrome) {
    NavChrome.CYBERPUNK -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.CYBERPUNK_OCTAGON,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
        centerReticleStyle = RadialHudCenterReticleStyle.CYBERPUNK_OCTAGON,
        useOctagonGeometry = true,
    )

    NavChrome.PIP_BOY -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.PIP_BOY_SCOPE,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
        centerReticleStyle = RadialHudCenterReticleStyle.PIP_BOY_CROSSHAIR,
    )

    NavChrome.STARGATE_COMMAND -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.STARGATE_CHEVRONS,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.CIRCLE,
        centerReticleStyle = RadialHudCenterReticleStyle.STARGATE_TACTICAL,
        tightSliceLabelTracking = true,
    )

    NavChrome.LEFT_RAIL -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.ART_DECO_STEPPED,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
        centerReticleStyle = RadialHudCenterReticleStyle.ART_DECO_DIAMOND,
    )

    NavChrome.FRUTIGER_AERO -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.FRUTIGER_AERO_RIM,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.CIRCLE,
        centerReticleStyle = RadialHudCenterReticleStyle.CIRCLE,
    )

    NavChrome.MAC_AQUA -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.MAC_AQUA_PORCELAIN,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.CIRCLE,
        centerReticleStyle = RadialHudCenterReticleStyle.CIRCLE,
    )

    NavChrome.BOTTOM_TERMINAL -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.STANDARD,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
        centerReticleStyle = RadialHudCenterReticleStyle.TERMINAL_CROSSHAIR,
    )

    NavChrome.WIN95_CLASSIC,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.TOP_PIVOT,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.WINAMP_CLASSIC,
    -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.STANDARD,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.BUTTON_SHAPE,
        centerReticleStyle = RadialHudCenterReticleStyle.SHARP_BUTTON_BORDER,
    )

    NavChrome.BOTTOM_DOCK,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.PSP_XMB,
    NavChrome.SKEUOMORPH,
    -> RadialHudChromeProfile(
        perimeterStyle = RadialHudPerimeterStyle.STANDARD,
        sliceFocusRingPolicy = RadialHudSliceFocusRingPolicy.CIRCLE,
        centerReticleStyle = RadialHudCenterReticleStyle.CIRCLE,
    )
}
