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
 * Exhaustive radial HUD geometry style for 3D viewport radial controls (radial pie menu, virtual
 * touch joystick, mouselook center reticle, stylus hover reticle, and precision loupe), resolved
 * strictly by [NavChrome] in [LookResolver.radialHudStyleFor].
 */
enum class RadialHudStyle {
    CYBERPUNK_OCTAGON,
    STANDARD,
}

/**
 * Resolves the [RadialHudStyle] strictly from [navChrome] so only [NavChrome.CYBERPUNK]
 * renders octagonal wireframe geometry while sibling chamfered packs such as
 * [NavChrome.STARGATE_COMMAND] retain their existing circular/tactical geometry.
 */
internal fun resolveRadialHudStyle(navChrome: NavChrome): RadialHudStyle = when (navChrome) {
    NavChrome.CYBERPUNK -> RadialHudStyle.CYBERPUNK_OCTAGON

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.TOP_PIVOT,
    NavChrome.LEFT_RAIL,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.PIP_BOY,
    NavChrome.STARGATE_COMMAND,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    NavChrome.FRUTIGER_AERO,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.SKEUOMORPH,
    -> RadialHudStyle.STANDARD
}
