package app.linkpoint.viewer.theme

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

    /** International Typographic Style strict column grid on a left rail with hairline rules and 0dp corners. */
    SWISS_GRID,

    /** Raw web brutalism with hard 1dp sharp boxes, 0dp corners, and exposed monospace headers. */
    BRUTALIST,

    /** Pre-flat tactile mobile chrome with soft rounded panels and filled segmented controls. */
    SKEUOMORPH,

    /** High-tech cyberpunk HUD with chamfered cuts, wireframe borders, and left telemetry rail. */
    CYBERPUNK,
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
