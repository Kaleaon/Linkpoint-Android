package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable

/**
 * Centralized accessibility and reduced-effects policy for Mac OS X Aqua (`LayoutPacks.MAC_AQUA`)
 * surfaces, gel capsules, pinstripe backdrops, and porcelain specular overlays.
 *
 * Constructed from [ResolvedLook] (or explicit [highContrast] and [glassEnabled] flags) without
 * silent WCAG AA defaults so every Aqua resolver inherits WCAG AAA contrast floors (`7.0:1` text
 * and `4.5:1` chrome) in High-Contrast mode and suppresses scanlines, porcelain specular
 * highlights, and gel glare whenever High-Contrast mode is active or glass effects are disabled.
 */
@Immutable
data class MacAquaAccessibilityPolicy(
    val highContrast: Boolean,
    val glassEnabled: Boolean,
    val textFloor: Double,
    val chromeFloor: Double,
    val allowPinstripe: Boolean,
    val allowPorcelainHighlights: Boolean,
    val allowGelSpecular: Boolean,
) {
    /**
     * `true` when non-transparent Aqua containers must collapse to opaque `alpha = 1f` fills.
     */
    val forceOpaqueContainer: Boolean
        get() = highContrast || !glassEnabled

    companion object {
        /**
         * Resolves the Mac OS Aqua accessibility policy from a [ResolvedLook] and [glassEnabled].
         */
        fun from(
            look: ResolvedLook,
            glassEnabled: Boolean = true,
        ): MacAquaAccessibilityPolicy = from(
            highContrast = look.highContrast,
            glassEnabled = glassEnabled,
            textFloor = look.textFloor,
            chromeFloor = look.chromeFloor,
        )

        /**
         * Resolves the Mac OS Aqua accessibility policy from explicit [highContrast] and
         * [glassEnabled] flags (for example inside `Modifier.Node` draw passes reading
         * `LocalHighContrastEnabled` and `LocalGlassEffectsEnabled`).
         */
        fun from(
            highContrast: Boolean,
            glassEnabled: Boolean = true,
            textFloor: Double = ColorContrast.textFloor(highContrast),
            chromeFloor: Double = ColorContrast.chromeFloor(highContrast),
        ): MacAquaAccessibilityPolicy {
            val allowEffects = !highContrast && glassEnabled
            return MacAquaAccessibilityPolicy(
                highContrast = highContrast,
                glassEnabled = glassEnabled,
                textFloor = textFloor,
                chromeFloor = chromeFloor,
                allowPinstripe = allowEffects,
                allowPorcelainHighlights = allowEffects,
                allowGelSpecular = allowEffects,
            )
        }
    }
}
