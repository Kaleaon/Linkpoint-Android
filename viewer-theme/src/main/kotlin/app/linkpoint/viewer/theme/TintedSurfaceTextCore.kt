package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Pure-JVM contrast-verified colors for text, icons, and optional borders placed on a
 * translucent tinted surface (such as status badges, contact set chips, and feedback icon boxes).
 *
 * Resolved via [resolveTintedSurfaceText] by compositing [containerColor] over every backdrop
 * surface with [ColorContrast.compositeOver] and clamping [contentColor] / [secondaryContentColor]
 * to [ColorContrast.textFloor] (`4.5:1` AA, `7.0:1` High-Contrast) and [borderColor] to
 * [ColorContrast.chromeFloor] (`3.0:1` AA, `4.5:1` High-Contrast).
 */
@Immutable
data class TintedSurfaceContentColors(
    val containerColor: Color,
    val contentColor: Color,
    val secondaryContentColor: Color,
    val borderColor: Color?,
)

/**
 * Resolves a translucent tinted container fill ([tintColor] at [tintAlpha]) together with
 * contrast-clamped foreground ([TintedSurfaceContentColors.contentColor],
 * [TintedSurfaceContentColors.secondaryContentColor]) and optional border
 * ([TintedSurfaceContentColors.borderColor]) colors.
 *
 * The translucent fill is composited over every opaque surface in [backdrops] via Porter-Duff
 * SrcOver ([ColorContrast.compositeOver]), and foregrounds are clamped against every resulting
 * surface via [ColorContrast.ensureMinContrastAgainstAll] using [ColorContrast.textFloor]
 * (`4.5:1` in AA mode, `7.0:1` when [highContrast] is `true`). Optional borders are clamped
 * against the same composited surfaces using [ColorContrast.chromeFloor] (`3.0:1` in AA mode,
 * `4.5:1` when [highContrast] is `true`).
 */
fun resolveTintedSurfaceText(
    tintColor: Color,
    tintAlpha: Float,
    backdrops: List<Color>,
    preferredContentColor: Color = tintColor,
    preferredSecondaryContentColor: Color = preferredContentColor,
    preferredBorderColor: Color? = null,
    highContrast: Boolean = false,
): TintedSurfaceContentColors {
    val hasTint = tintColor != Color.Transparent && tintColor != Color.Unspecified
    val clampedAlpha = tintAlpha.coerceIn(0f, 1f)
    val opaqueBackdrops = backdrops
        .filter { it != Color.Unspecified && it != Color.Transparent }
        .map { it.copy(alpha = 1f) }
        .distinct()
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    fun resolveForAlpha(candidateAlpha: Float): TintedSurfaceContentColors {
        val candidateContainer = if (hasTint) {
            tintColor.copy(alpha = 1f).copy(alpha = candidateAlpha)
        } else {
            Color.Transparent
        }
        val compositedBackdrops = if (hasTint && candidateAlpha > 0f) {
            opaqueBackdrops.map { bg -> ColorContrast.compositeOver(candidateContainer, bg) }.distinct()
        } else {
            opaqueBackdrops
        }
        val contentColor = if (preferredContentColor == Color.Transparent || preferredContentColor == Color.Unspecified) {
            preferredContentColor
        } else {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = preferredContentColor.copy(alpha = 1f),
                backgrounds = compositedBackdrops,
                minRatio = textFloor,
            )
        }
        val secondaryContentColor = when {
            preferredSecondaryContentColor == preferredContentColor -> contentColor

            preferredSecondaryContentColor == Color.Transparent ||
                preferredSecondaryContentColor == Color.Unspecified -> preferredSecondaryContentColor

            else -> ColorContrast.ensureMinContrastAgainstAll(
                fg = preferredSecondaryContentColor.copy(alpha = 1f),
                backgrounds = compositedBackdrops,
                minRatio = textFloor,
            )
        }
        val borderColor = preferredBorderColor?.let { rawBorder ->
            if (rawBorder == Color.Transparent || rawBorder == Color.Unspecified) {
                rawBorder
            } else {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = rawBorder.copy(alpha = 1f),
                    backgrounds = compositedBackdrops,
                    minRatio = chromeFloor,
                )
            }
        }
        return TintedSurfaceContentColors(
            containerColor = candidateContainer,
            contentColor = contentColor,
            secondaryContentColor = secondaryContentColor,
            borderColor = borderColor,
        )
    }

    fun meetsFloors(candidate: TintedSurfaceContentColors): Boolean {
        if (opaqueBackdrops.isEmpty()) return true
        val compositedBackdrops = if (hasTint && candidate.containerColor.alpha > 0f) {
            opaqueBackdrops.map { bg -> ColorContrast.compositeOver(candidate.containerColor, bg) }.distinct()
        } else {
            opaqueBackdrops
        }
        val checkContent = candidate.contentColor != Color.Transparent && candidate.contentColor != Color.Unspecified
        val checkSecondary = candidate.secondaryContentColor != Color.Transparent &&
            candidate.secondaryContentColor != Color.Unspecified
        val border = candidate.borderColor
        val checkBorder = border != null && border != Color.Transparent && border != Color.Unspecified
        for (bg in compositedBackdrops) {
            if (checkContent && ColorContrast.contrastRatio(candidate.contentColor, bg) < textFloor) {
                return false
            }
            if (checkSecondary && ColorContrast.contrastRatio(candidate.secondaryContentColor, bg) < textFloor) {
                return false
            }
            if (checkBorder && ColorContrast.contrastRatio(border, bg) < chromeFloor) {
                return false
            }
        }
        return true
    }

    val initial = resolveForAlpha(clampedAlpha)
    if (!hasTint || clampedAlpha <= 0f || meetsFloors(initial)) {
        return initial
    }

    var lo = 0f
    var hi = clampedAlpha
    var best = resolveForAlpha(0f)
    repeat(12) {
        val mid = (lo + hi) * 0.5f
        val candidate = resolveForAlpha(mid)
        if (meetsFloors(candidate)) {
            lo = mid
            best = candidate
        } else {
            hi = mid
        }
    }
    return best
}

/**
 * Convenience [ColorScheme] overload of [resolveTintedSurfaceText] that composites the translucent
 * tint over [ColorScheme.surface], [ColorScheme.surfaceContainerLow],
 * [ColorScheme.surfaceContainerHigh], and any [extraBackdrops].
 */
fun ColorScheme.resolveTintedSurfaceText(
    tintColor: Color,
    tintAlpha: Float,
    preferredContentColor: Color = tintColor,
    preferredSecondaryContentColor: Color = preferredContentColor,
    preferredBorderColor: Color? = null,
    extraBackdrops: List<Color> = emptyList(),
    highContrast: Boolean = false,
): TintedSurfaceContentColors {
    val backdrops = buildList(3 + extraBackdrops.size) {
        add(surface)
        add(surfaceContainerLow)
        add(surfaceContainerHigh)
        addAll(extraBackdrops)
    }
    return resolveTintedSurfaceText(
        tintColor = tintColor,
        tintAlpha = tintAlpha,
        backdrops = backdrops,
        preferredContentColor = preferredContentColor,
        preferredSecondaryContentColor = preferredSecondaryContentColor,
        preferredBorderColor = preferredBorderColor,
        highContrast = highContrast,
    )
}

/**
 * Convenience [ColorScheme] + [ResolvedLook] overload of [resolveTintedSurfaceText] that
 * composites the translucent tint over [ColorScheme.surface], [ColorScheme.surfaceContainerLow],
 * [ColorScheme.surfaceContainerHigh], [ResolvedLook.cardContrastBackdrops] (including
 * [ResolvedLook.glossCardSurface] for [SurfaceTreatment.GLOSS] and
 * [ResolvedLook.frostedCardEnvelope] for [SurfaceTreatment.FROSTED]), and any [extraBackdrops].
 *
 * When [ResolvedLook.usesWireframeChromePolicy] is active ([ChromeProfile.BRUTALIST] and
 * [ChromeProfile.TERMINAL_CRT]), enforces the wireframe box contract by returning an opaque
 * [ColorScheme.surfaceContainerLowest] container fill, WCAG-clamped foregrounds against that
 * container, and an opaque non-null [TintedSurfaceContentColors.borderColor] clamped against
 * the container and backdrop surfaces (falling back to [ResolvedLook.wireframeInactiveBorderColor]).
 */
fun ColorScheme.resolveTintedSurfaceText(
    look: ResolvedLook,
    tintColor: Color,
    tintAlpha: Float,
    preferredContentColor: Color = tintColor,
    preferredSecondaryContentColor: Color = preferredContentColor,
    preferredBorderColor: Color? = null,
    extraBackdrops: List<Color> = emptyList(),
    highContrast: Boolean = look.highContrast,
): TintedSurfaceContentColors {
    val effectiveHighContrast = highContrast || look.highContrast
    if (look.usesWireframeChromePolicy) {
        val textFloor = ColorContrast.textFloor(effectiveHighContrast)
        val chromeFloor = ColorContrast.chromeFloor(effectiveHighContrast)
        val containerColor = surfaceContainerLowest.copy(alpha = 1f)
        val contentColor = if (preferredContentColor == Color.Transparent || preferredContentColor == Color.Unspecified) {
            preferredContentColor
        } else {
            ColorContrast.ensureMinContrast(
                fg = preferredContentColor.copy(alpha = 1f),
                bg = containerColor,
                minRatio = textFloor,
            )
        }
        val secondaryContentColor = when {
            preferredSecondaryContentColor == preferredContentColor -> contentColor

            preferredSecondaryContentColor == Color.Transparent ||
                preferredSecondaryContentColor == Color.Unspecified -> preferredSecondaryContentColor

            else -> ColorContrast.ensureMinContrast(
                fg = preferredSecondaryContentColor.copy(alpha = 1f),
                bg = containerColor,
                minRatio = textFloor,
            )
        }
        val rawBorder = preferredBorderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
            ?: tintColor.takeIf { it != Color.Transparent && it != Color.Unspecified }
            ?: look.wireframeInactiveBorderColor(this)
        val borderBackdrops = buildList(4 + look.cardContrastBackdrops.size + extraBackdrops.size) {
            add(containerColor)
            add(surface)
            add(surfaceContainerLow)
            add(surfaceContainerHigh)
            addAll(look.cardContrastBackdrops)
            addAll(extraBackdrops)
        }
            .filter { it != Color.Unspecified && it != Color.Transparent }
            .map { it.copy(alpha = 1f) }
            .distinct()
        val borderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorder.copy(alpha = 1f),
            backgrounds = borderBackdrops,
            minRatio = chromeFloor,
        )
        return TintedSurfaceContentColors(
            containerColor = containerColor,
            contentColor = contentColor,
            secondaryContentColor = secondaryContentColor,
            borderColor = borderColor,
        )
    }

    return resolveTintedSurfaceText(
        tintColor = tintColor,
        tintAlpha = tintAlpha,
        preferredContentColor = preferredContentColor,
        preferredSecondaryContentColor = preferredSecondaryContentColor,
        preferredBorderColor = preferredBorderColor,
        extraBackdrops = buildList(look.cardContrastBackdrops.size + extraBackdrops.size) {
            addAll(look.cardContrastBackdrops)
            addAll(extraBackdrops)
        },
        highContrast = effectiveHighContrast,
    )
}
