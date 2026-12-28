package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable

/**
 * Centralized accessibility and reduced-effects policy for Frutiger Aero (`LayoutPacks.FRUTIGER_AERO`)
 * HUD orbs and glossy surfaces.
 *
 * Constructed from [ResolvedLook] (or explicit [surfaceTreatment], [highContrast], and
 * [glassEnabled] flags) without silent WCAG AA defaults so every Aero HUD orb inherits WCAG AAA
 * contrast floors (`7.0:1` text and `4.5:1` chrome) in High-Contrast mode and suppresses
 * translucent specular orb gloss whenever High-Contrast mode is active, glass effects are disabled,
 * or [LookResolver.effectiveSurfaceTreatment] has downgraded [SurfaceTreatment.GLOSS] to
 * [SurfaceTreatment.STANDARD].
 */
@Immutable
data class FrutigerAeroAccessibilityPolicy(
    val highContrast: Boolean,
    val glassEnabled: Boolean,
    val textFloor: Double,
    val chromeFloor: Double,
    val allowOrbGloss: Boolean,
) {
    /**
     * `true` when non-transparent Frutiger Aero HUD orb containers must collapse to opaque
     * `alpha = 1f` fills.
     */
    val forceOpaqueContainer: Boolean
        get() = highContrast || !glassEnabled

    companion object {
        /**
         * Resolves the Frutiger Aero accessibility policy from a [ResolvedLook] and [glassEnabled].
         *
         * Never falls back to raw [NavChrome.FRUTIGER_AERO]: [allowOrbGloss] requires
         * `look.surfaceTreatment == SurfaceTreatment.GLOSS`, `!highContrast`, and `glassEnabled`.
         */
        fun from(
            look: ResolvedLook,
            glassEnabled: Boolean = true,
            highContrast: Boolean = look.highContrast,
        ): FrutigerAeroAccessibilityPolicy {
            val effectiveHighContrast = look.highContrast || highContrast
            return from(
                surfaceTreatment = look.surfaceTreatment,
                highContrast = effectiveHighContrast,
                glassEnabled = glassEnabled,
                textFloor = maxOf(look.textFloor, ColorContrast.textFloor(effectiveHighContrast)),
                chromeFloor = maxOf(look.chromeFloor, ColorContrast.chromeFloor(effectiveHighContrast)),
            )
        }

        /**
         * Resolves the Frutiger Aero accessibility policy from explicit [surfaceTreatment],
         * [highContrast], and [glassEnabled] flags without silent WCAG AA fallbacks.
         */
        fun from(
            surfaceTreatment: SurfaceTreatment,
            highContrast: Boolean,
            glassEnabled: Boolean = true,
            textFloor: Double = ColorContrast.textFloor(highContrast),
            chromeFloor: Double = ColorContrast.chromeFloor(highContrast),
        ): FrutigerAeroAccessibilityPolicy = FrutigerAeroAccessibilityPolicy(
            highContrast = highContrast,
            glassEnabled = glassEnabled,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
            allowOrbGloss = surfaceTreatment == SurfaceTreatment.GLOSS && !highContrast && glassEnabled,
        )
    }
}
