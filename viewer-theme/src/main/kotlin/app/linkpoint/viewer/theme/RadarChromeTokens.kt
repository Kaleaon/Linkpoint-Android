package app.linkpoint.viewer.theme

/**
 * Exhaustive tactical perimeter style for the People radar scope, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class RadarPerimeterStyle {
    PIP_BOY_SCOPE,
    STARGATE_CHEVRONS,
    LIQUID_GLASS_HALO,
    ORBITAL_DUAL_RING,
    M3_SUBTLE_FILL,
    RETRO_BEVEL_RING,
    GLOSS_SPECULAR_RING,
    XMB_SILK_RING,
    CYBERPUNK_CHAMFER,
    TOP_PIVOT_TICKS,
    ART_DECO_PERIMETER,
    STANDARD,
}

/**
 * Exhaustive peripheral reticle style for SoundRadarOverlay, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class SoundRadarReticleStyle {
    STARGATE_CHEVRONS,
    PIP_BOY_COMPASS,
    CYBERPUNK_OCTAGON,
    FRUTIGER_AERO_ORB,
    ART_DECO_PERIMETER,
    CARDINAL_TICKS,
}

/**
 * Exhaustive crosshair color policy for the People radar scope, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class RadarCrosshairStyle {
    STARGATE_RETICLE,
    CYBERPUNK,
    TOP_PIVOT_PRIMARY,
    ART_DECO,
    PIP_BOY_DELEGATED,
    STANDARD_OUTLINE,
}

/**
 * Exhaustive concentric ring color policy for the People radar scope, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class RadarRingStyle {
    STARGATE_TACTICAL,
    CYBERPUNK,
    ART_DECO,
    PIP_BOY,
    STANDARD,
}
