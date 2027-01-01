package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolves surface opacity for projected 3D viewport overlays (`ProjectedLookAtCrosshairOverlay`,
 * `ProjectedWorldLabelOverlay`) from [look] and [glassEnabled].
 *
 * Forces `1f` (fully opaque) whenever [ResolvedLook.highContrast] is enabled, [glassEnabled] is
 * disabled, or [ResolvedLook.hudOverlaySurfaceAlpha] requires opaque surfaces (such as Brutalist
 * mode); otherwise preserves [translucentAlpha] clamped to `[0f, 1f]`.
 */
fun resolveProjectedOverlaySurfaceAlpha(
    look: ResolvedLook,
    glassEnabled: Boolean,
    translucentAlpha: Float,
): Float = if (look.highContrast || !glassEnabled || look.hudOverlaySurfaceAlpha >= 1f) {
    1f
} else {
    translucentAlpha.coerceIn(0f, 1f)
}

/**
 * Resolves the border stroke width for projected spatial pin pills.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) enforce
 * [ResolvedLook.controlBorderWidth] (`1.dp` in Brutalist); other packs retain `2.dp` (selected)
 * and `1.25.dp` (unselected).
 */
fun resolveProjectedSpatialPinBorderWidth(
    look: ResolvedLook,
    isSelected: Boolean,
): Dp = if (look.hudOverlaySurfaceAlpha >= 1f) {
    look.controlBorderWidth
} else if (isSelected) {
    2.dp
} else {
    1.25.dp
}

/**
 * Resolves the border alpha for projected spatial pin pills.
 *
 * Selected pins always render at `1f`. Unselected pins in opaque overlay profiles
 * (`look.hudOverlaySurfaceAlpha >= 1f`) honor [ResolvedLook.hudOverlayBorderAlpha] (`1f` in
 * Brutalist); other packs retain `0.85f`.
 */
fun resolveProjectedSpatialPinBorderAlpha(
    look: ResolvedLook,
    isSelected: Boolean,
): Float = if (isSelected) {
    1f
} else if (look.hudOverlaySurfaceAlpha >= 1f) {
    look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
} else {
    0.85f
}

/**
 * Resolves the border alpha for projected 3D overlay frames (such as render metadata badges).
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) honor
 * [ResolvedLook.hudOverlayBorderAlpha] (`1f` in Brutalist); other packs retain [translucentAlpha]
 * clamped to `[0f, 1f]` (defaulting to `0.85f`).
 */
fun resolveProjectedOverlayBorderAlpha(
    look: ResolvedLook,
    translucentAlpha: Float = 0.85f,
): Float = if (look.hudOverlaySurfaceAlpha >= 1f) {
    look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
} else {
    translucentAlpha.coerceIn(0f, 1f)
}

/**
 * Resolves the border alpha for projected render metadata badges.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) honor
 * [ResolvedLook.hudOverlayBorderAlpha] (`1f` in Brutalist); other packs retain `0.85f`.
 */
fun resolveProjectedMetadataBorderAlpha(
    look: ResolvedLook,
): Float = resolveProjectedOverlayBorderAlpha(look, translucentAlpha = 0.85f)

/**
 * Resolves the border color for projected render metadata badges.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) honor
 * [ResolvedLook.hudOverlayBorderAlpha] (`1f` in Brutalist); other packs retain `0.85f`.
 */
fun resolveProjectedMetadataBorderColor(
    baseColor: Color,
    look: ResolvedLook,
): Color {
    val useOpaqueHudBorders = look.hudOverlaySurfaceAlpha >= 1f
    val borderAlpha = if (useOpaqueHudBorders) {
        look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
    } else {
        resolveProjectedMetadataBorderAlpha(look)
    }
    return baseColor.copy(alpha = borderAlpha)
}

/**
 * Resolves the anchor stem alpha for projected spatial pins.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) honor
 * [ResolvedLook.hudOverlayBorderAlpha] (`1f` in Brutalist); other packs retain `0.95f`
 * (selected) and `0.72f` (unselected).
 */
fun resolveProjectedSpatialPinStemAlpha(
    look: ResolvedLook,
    isSelected: Boolean,
): Float = if (look.hudOverlaySurfaceAlpha >= 1f) {
    look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
} else if (isSelected) {
    0.95f
} else {
    0.72f
}

/**
 * Resolves the stroke cap for projected spatial pin anchor stems.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) use
 * square [StrokeCap.Butt] ends; other packs retain [StrokeCap.Round].
 */
fun resolveProjectedSpatialPinStemCap(
    look: ResolvedLook,
): StrokeCap = if (look.hudOverlaySurfaceAlpha >= 1f) {
    StrokeCap.Butt
} else {
    StrokeCap.Round
}

/**
 * Returns whether projected spatial pin anchor dots draw a translucent drop-shadow halo ring.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) disable
 * anchor shadow rings to enforce the zero-shadow invariant; other packs draw the halo ring.
 */
fun shouldDrawProjectedSpatialPinShadowRing(
    look: ResolvedLook,
): Boolean = look.hudOverlaySurfaceAlpha < 1f

/**
 * Resolves the anchor shadow ring alpha for projected spatial pins.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) disable
 * the shadow ring (`0f`); other packs retain `0.55f`.
 */
fun resolveProjectedSpatialPinAnchorShadowAlpha(look: ResolvedLook): Float = if (shouldDrawProjectedSpatialPinShadowRing(look)) {
    0.55f
} else {
    0f
}

/**
 * Resolves the border stroke width for emphasized projected 3D overlays (live voice captions,
 * X-Ray nameplates, and object budget frames).
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, including Brutalist mode) enforce
 * [ResolvedLook.controlBorderWidth] (`1.dp` in Brutalist); other packs preserve [preferredWidth].
 */
fun resolveProjectedEmphasisBorderWidth(
    look: ResolvedLook,
    preferredWidth: Dp = 1.5.dp,
): Dp = if (look.hudOverlaySurfaceAlpha >= 1f) {
    look.controlBorderWidth
} else {
    preferredWidth
}

/**
 * Resolves a severity-tinted badge container fill for projected 3D overlays.
 *
 * Opaque overlay profiles (`look.hudOverlaySurfaceAlpha >= 1f`, [ResolvedLook.highContrast], or
 * `!glassEnabled`) composite [severityColor] over [surfaceContainer] at alpha `1f`; translucent
 * profiles preserve [severityColor] at [translucentAlpha].
 */
fun resolveProjectedSeverityBadgeContainerColor(
    severityColor: Color,
    surfaceContainer: Color,
    look: ResolvedLook,
    glassEnabled: Boolean = true,
    translucentAlpha: Float = 0.28f,
): Color {
    val clampedAlpha = translucentAlpha.coerceIn(0f, 1f)
    return if (look.highContrast || !glassEnabled || look.hudOverlaySurfaceAlpha >= 1f) {
        ColorContrast.blend(
            a = surfaceContainer,
            b = severityColor,
            fraction = clampedAlpha,
        ).copy(alpha = 1f)
    } else {
        severityColor.copy(alpha = clampedAlpha)
    }
}

data class ProjectedBudgetBadgeColors(
    val containerColor: Color,
    val borderColor: Color,
    val textColor: Color,
)

/**
 * Maps a [ParcelBudgetSeverity] tier to a theme-aware semantic accent color from [colorScheme] and
 * [lpColors] rather than reading hardcoded Material ARGB literals.
 */
fun resolveParcelBudgetSeverityAccent(
    severity: ParcelBudgetSeverity,
    colorScheme: ColorScheme,
    lpColors: LinkpointColors,
): Color = when (severity) {
    ParcelBudgetSeverity.LOW -> lpColors.ok
    ParcelBudgetSeverity.MEDIUM -> lpColors.warn
    ParcelBudgetSeverity.HIGH -> ColorContrast.blend(lpColors.warn, colorScheme.error, 0.5f)
    ParcelBudgetSeverity.CRITICAL -> colorScheme.error
}

fun resolveProjectedBudgetBadgeColors(
    severityColor: Color,
    surfaceContainer: Color,
    pillFill: Color,
    defaultTextColor: Color,
    look: ResolvedLook,
    glassEnabled: Boolean = true,
): ProjectedBudgetBadgeColors {
    val containerColor = resolveProjectedSeverityBadgeContainerColor(
        severityColor = severityColor,
        surfaceContainer = surfaceContainer,
        look = look,
        glassEnabled = glassEnabled,
    )
    val borderColor = resolveProjectedOverlayBorderColor(
        rawBorder = severityColor,
        fillColor = pillFill,
        minRatio = look.chromeFloor,
    )
    val badgeTextEnvelope = if (containerColor.alpha >= 1f) {
        emptyList()
    } else {
        resolveProjectedOverlayBackdropEnvelope(pillFill).flatMap { pillBg ->
            listOf(
                compositeProjectedOverlayOverOpaque(containerColor, pillBg),
                ColorContrast.compositeOver(containerColor, pillBg),
            )
        }
    }
    val textColor = resolveProjectedOverlayTextColor(
        rawColor = defaultTextColor,
        fillColor = containerColor,
        minRatio = look.textFloor,
        overrideEnvelope = badgeTextEnvelope,
    )
    return ProjectedBudgetBadgeColors(
        containerColor = containerColor,
        borderColor = borderColor,
        textColor = textColor,
    )
}

fun resolveProjectedBudgetBadgeColorMap(
    colorScheme: ColorScheme,
    lpColors: LinkpointColors,
    pillFill: Color,
    defaultTextColor: Color,
    look: ResolvedLook,
    glassEnabled: Boolean = true,
): Map<ParcelBudgetSeverity, ProjectedBudgetBadgeColors> = ParcelBudgetSeverity.entries.associateWith { severity ->
    resolveProjectedBudgetBadgeColors(
        severityColor = resolveParcelBudgetSeverityAccent(
            severity = severity,
            colorScheme = colorScheme,
            lpColors = lpColors,
        ),
        surfaceContainer = colorScheme.surfaceContainer,
        pillFill = pillFill,
        defaultTextColor = defaultTextColor,
        look = look,
        glassEnabled = glassEnabled,
    )
}

/**
 * Resolves WCAG 2.2 contrast-safe container, border, and text colors for a [ParcelBudgetSeverity]
 * badge rendered inside a card surface (such as `ParcelBudgetObjectRowCard`), enforcing
 * [ResolvedLook.chromeFloor] for borders and [ResolvedLook.textFloor] for text against the
 * composited card background.
 */
fun resolveParcelBudgetCardBadgeColors(
    severity: ParcelBudgetSeverity,
    colorScheme: ColorScheme,
    lpColors: LinkpointColors,
    cardSurface: Color,
    look: ResolvedLook,
    tintAlpha: Float = 0.22f,
): ProjectedBudgetBadgeColors {
    val accent = resolveParcelBudgetSeverityAccent(
        severity = severity,
        colorScheme = colorScheme,
        lpColors = lpColors,
    )
    val clampedAlpha = tintAlpha.coerceIn(0f, 1f)
    val forceOpaqueContainer = look.chromeProfile == ChromeProfile.BRUTALIST ||
        look.highContrast ||
        look.hudOverlaySurfaceAlpha >= 1f
    val opaqueCardSurface = ColorContrast.compositeOver(cardSurface, colorScheme.surface)
    val effectiveBadgeBackground = ColorContrast.compositeOver(
        foreground = accent.copy(alpha = clampedAlpha),
        background = opaqueCardSurface,
    )
    val containerColor = if (forceOpaqueContainer) {
        effectiveBadgeBackground
    } else {
        accent.copy(alpha = clampedAlpha)
    }
    val borderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = accent,
        bg1 = opaqueCardSurface,
        bg2 = effectiveBadgeBackground,
        minRatio = look.chromeFloor,
    )
    val textColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.onSurface,
        bg = effectiveBadgeBackground,
        minRatio = look.textFloor,
    )
    return ProjectedBudgetBadgeColors(
        containerColor = containerColor,
        borderColor = borderColor,
        textColor = textColor,
    )
}

/**
 * Applies [resolveProjectedOverlaySurfaceAlpha] to [baseColor].
 */
fun resolveProjectedOverlaySurfaceColor(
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
fun compositeProjectedOverlayOverOpaque(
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
fun resolveProjectedOverlayBackdropEnvelope(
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
 * [ResolvedLook.chromeFloor]) against the worst-case backdrop envelope for [fillColor], escalating
 * [borderAlpha] toward `1f` in `0.05f` steps whenever composited contrast falls below [minRatio].
 */
fun resolveProjectedOverlayBorderColor(
    rawBorder: Color,
    fillColor: Color,
    minRatio: Double,
    aeroHighlight: Color? = null,
    overrideEnvelope: List<Color> = emptyList(),
    borderAlpha: Float = 1f,
): Color = resolveProjectedOverlayBorderColor(
    rawBorder = rawBorder,
    backgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = fillColor,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = overrideEnvelope,
    ),
    minRatio = minRatio,
    borderAlpha = borderAlpha,
)

/**
 * Clamps a projected overlay chrome border color [rawBorder] to at least [minRatio] (typically
 * [ResolvedLook.chromeFloor]) against a precomputed list of [backgrounds], escalating
 * [borderAlpha] toward `1f` in `0.05f` steps whenever composited contrast falls below [minRatio].
 */
fun resolveProjectedOverlayBorderColor(
    rawBorder: Color,
    backgrounds: List<Color>,
    minRatio: Double,
    borderAlpha: Float = 1f,
): Color {
    val clamped = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawBorder,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )
    var alpha = borderAlpha.coerceIn(0f, 1f)
    if (alpha >= 1f || backgrounds.isEmpty()) {
        return clamped.copy(alpha = alpha)
    }
    while (alpha < 1f) {
        val candidate = clamped.copy(alpha = alpha)
        if (backgrounds.all { bg -> ColorContrast.compositedContrastRatio(candidate, bg) >= minRatio }) {
            return candidate
        }
        alpha = (alpha + 0.05f).coerceAtMost(1f)
    }
    return clamped.copy(alpha = 1f)
}

/**
 * Clamps a projected overlay text color [rawColor] to at least [minRatio] (typically
 * [ResolvedLook.textFloor]) against the worst-case backdrop envelope for [fillColor].
 */
fun resolveProjectedOverlayTextColor(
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
class ProjectedOverlayTextColorCache(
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
