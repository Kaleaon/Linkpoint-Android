package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolves surface opacity for projected 3D viewport overlays (`ProjectedLookAtCrosshairOverlay`,
 * `ProjectedWorldLabelOverlay`) from [look] and [glassEnabled].
 *
 * Forces `1f` (fully opaque) whenever [ResolvedLook.highContrast] is enabled or [glassEnabled] is
 * disabled; otherwise preserves [translucentAlpha] clamped to `[0f, 1f]`.
 */
internal fun resolveProjectedOverlaySurfaceAlpha(
    look: ResolvedLook,
    glassEnabled: Boolean,
    translucentAlpha: Float,
): Float = if (look.highContrast || !glassEnabled) {
    1f
} else {
    translucentAlpha.coerceIn(0f, 1f)
}

/**
 * Applies [resolveProjectedOverlaySurfaceAlpha] to [baseColor].
 */
internal fun resolveProjectedOverlaySurfaceColor(
    baseColor: Color,
    look: ResolvedLook,
    glassEnabled: Boolean,
    translucentAlpha: Float,
): Color = baseColor.copy(
    alpha = resolveProjectedOverlaySurfaceAlpha(
        look = look,
        glassEnabled = glassEnabled,
        translucentAlpha = translucentAlpha,
    ),
)

/**
 * Composites [fg] over opaque [bg] using linear sRGB SrcOver blending with [alpha].
 */
internal fun compositeProjectedOverlayOverOpaque(
    fg: Color,
    bg: Color,
    alpha: Float = fg.alpha,
): Color {
    val a = alpha.coerceIn(0f, 1f)
    val inv = 1f - a
    return Color(
        red = fg.red * a + bg.red * inv,
        green = fg.green * a + bg.green * inv,
        blue = fg.blue * a + bg.blue * inv,
        alpha = 1f,
    )
}

/**
 * Builds the worst-case opaque 3D viewport backdrop envelope for [fillColor].
 *
 * - If [overrideEnvelope] is non-empty (e.g., Liquid Glass or Mac Aqua porcelain envelopes), it is
 *   returned directly.
 * - If [fillColor] is opaque (`alpha >= 1f`, including all High Contrast surfaces), only the solid
 *   fill (plus peak Frutiger Aero gloss compositing when [aeroHighlight] is non-null) is included.
 * - If [fillColor] is translucent, the envelope includes the solid fill plus both sRGB SrcOver and
 *   canonical [ColorContrast.compositeOver] composites over pure black and pure white (and peak
 *   Frutiger Aero gloss composites when [aeroHighlight] is non-null).
 */
internal fun resolveProjectedOverlayBackdropEnvelope(
    fillColor: Color,
    aeroHighlight: Color? = null,
    overrideEnvelope: List<Color> = emptyList(),
): List<Color> {
    if (overrideEnvelope.isNotEmpty()) return overrideEnvelope

    val opaqueFill = fillColor.copy(alpha = 1f)
    if (fillColor.alpha >= 1f) {
        return if (aeroHighlight != null) {
            listOf(
                opaqueFill,
                ColorContrast.aeroGlossCompositedSurface(opaqueFill, aeroHighlight),
            )
        } else {
            listOf(opaqueFill)
        }
    }

    val overBlackSrgb = compositeProjectedOverlayOverOpaque(fillColor, ColorContrast.BLACK)
    val overWhiteSrgb = compositeProjectedOverlayOverOpaque(fillColor, ColorContrast.WHITE)
    val overBlackCanonical = ColorContrast.compositeOver(fillColor, ColorContrast.BLACK)
    val overWhiteCanonical = ColorContrast.compositeOver(fillColor, ColorContrast.WHITE)
    return if (aeroHighlight != null) {
        listOf(
            opaqueFill,
            overBlackSrgb,
            overWhiteSrgb,
            overBlackCanonical,
            overWhiteCanonical,
            ColorContrast.aeroGlossCompositedSurface(overBlackSrgb, aeroHighlight),
            ColorContrast.aeroGlossCompositedSurface(overWhiteSrgb, aeroHighlight),
        )
    } else {
        listOf(
            opaqueFill,
            overBlackSrgb,
            overWhiteSrgb,
            overBlackCanonical,
            overWhiteCanonical,
        )
    }
}

/**
 * Clamps a projected overlay chrome border color [rawBorder] to at least [minRatio] (typically
 * [ResolvedLook.chromeFloor]) against the worst-case backdrop envelope for [fillColor].
 */
internal fun resolveProjectedOverlayBorderColor(
    rawBorder: Color,
    fillColor: Color,
    minRatio: Double,
    aeroHighlight: Color? = null,
    overrideEnvelope: List<Color> = emptyList(),
): Color = ColorContrast.ensureMinContrastAgainstAll(
    fg = rawBorder,
    backgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = fillColor,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = overrideEnvelope,
    ),
    minRatio = minRatio,
)

/**
 * Clamps a projected overlay chrome border color [rawBorder] to at least [minRatio] (typically
 * [ResolvedLook.chromeFloor]) against a precomputed list of [backgrounds].
 */
internal fun resolveProjectedOverlayBorderColor(
    rawBorder: Color,
    backgrounds: List<Color>,
    minRatio: Double,
): Color = ColorContrast.ensureMinContrastAgainstAll(
    fg = rawBorder,
    backgrounds = backgrounds,
    minRatio = minRatio,
)

/**
 * Clamps a projected overlay text color [rawColor] to at least [minRatio] (typically
 * [ResolvedLook.textFloor]) against the worst-case backdrop envelope for [fillColor].
 */
internal fun resolveProjectedOverlayTextColor(
    rawColor: Color,
    fillColor: Color,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    aeroHighlight: Color? = null,
    overrideEnvelope: List<Color> = emptyList(),
): Color = ColorContrast.ensureMinContrastAgainstAll(
    fg = rawColor,
    backgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = fillColor,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = overrideEnvelope,
    ),
    minRatio = minRatio,
)

/**
 * Bounded LRU cache mapping raw ARGB text colors to contrast-resolved Compose [Color] values for a
 * fixed ([fillColor], [minRatio]) pair so `Canvas` draw loops remain allocation-free across frames.
 */
internal class ProjectedOverlayTextColorCache(
    fillColor: Color,
    private val minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    private val maxEntries: Int = PROJECTED_OVERLAY_TEXT_COLOR_CACHE_MAX_ENTRIES,
    aeroHighlight: Color? = null,
    overrideEnvelope: List<Color> = emptyList(),
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, got $maxEntries" }
    }

    private val backgrounds: List<Color> = resolveProjectedOverlayBackdropEnvelope(
        fillColor = fillColor,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = overrideEnvelope,
    )

    private val entries = object : LinkedHashMap<Int, Color>(
        minOf(maxEntries, 32),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Color>?): Boolean = size > maxEntries
    }

    val size: Int
        get() = entries.size

    fun resolve(colorArgb: Int): Color {
        entries[colorArgb]?.let { return it }
        val resolved = ColorContrast.ensureMinContrastAgainstAll(
            fg = Color(colorArgb),
            backgrounds = backgrounds,
            minRatio = minRatio,
        )
        entries[colorArgb] = resolved
        return resolved
    }
}

private const val PROJECTED_OVERLAY_TEXT_COLOR_CACHE_MAX_ENTRIES = 64
