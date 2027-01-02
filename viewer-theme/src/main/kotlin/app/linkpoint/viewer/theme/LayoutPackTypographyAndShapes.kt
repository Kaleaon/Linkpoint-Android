package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.layout.LpLayoutModel

internal fun layoutPackShapesFor(pack: LayoutPack): Shapes = when {
    pack.key == LayoutPacks.CYBERPUNK.key -> {
        val small = pack.cornerSmall.coerceAtLeast(4.dp)
        val large = pack.cornerLarge.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE)
        Shapes(
            extraSmall = cyberpunkChamferShape(small),
            small = cyberpunkChamferShape(small),
            medium = cyberpunkChamferShape(large),
            large = cyberpunkChamferShape(large),
            extraLarge = cyberpunkChamferShape(large),
        )
    }

    pack.look.card == CardStyle.CHAMFER -> {
        val small = pack.cornerSmall.coerceAtLeast(4.dp)
        val medium = pack.cornerMedium.coerceAtLeast(6.dp)
        val large = pack.cornerLarge.coerceAtLeast(8.dp)
        Shapes(
            extraSmall = CutCornerShape(small),
            small = CutCornerShape(small),
            medium = CutCornerShape(medium),
            large = CutCornerShape(large),
            extraLarge = CutCornerShape(large),
        )
    }

    pack.key == LayoutPacks.M3_EXPRESSIVE.key -> {
        Shapes(
            extraSmall = RoundedCornerShape(LayoutPacks.M3_EXPRESSIVE_CORNER_EXTRA_SMALL),
            small = RoundedCornerShape(pack.cornerSmall),
            medium = RoundedCornerShape(pack.cornerMedium),
            large = RoundedCornerShape(pack.cornerLarge),
            extraLarge = RoundedCornerShape(LayoutPacks.M3_EXPRESSIVE_CORNER_EXTRA_LARGE),
        )
    }

    pack.key == LayoutPacks.LCARS.key -> {
        Shapes(
            extraSmall = RoundedCornerShape(LayoutPacks.LCARS_CORNER_EXTRA_SMALL),
            small = RoundedCornerShape(LayoutPacks.LCARS_CORNER_SMALL),
            medium = RoundedCornerShape(pack.cornerMedium),
            large = RoundedCornerShape(pack.cornerLarge),
            extraLarge = RoundedCornerShape(pack.cornerLarge),
        )
    }

    else -> {
        Shapes(
            extraSmall = RoundedCornerShape(pack.cornerSmall),
            small = RoundedCornerShape(pack.cornerSmall),
            medium = RoundedCornerShape(pack.cornerMedium),
            large = RoundedCornerShape(pack.cornerLarge),
            extraLarge = RoundedCornerShape(pack.cornerLarge),
        )
    }
}

/**
 * Applies Dyslexia Reading Mode overrides to a reading [TextStyle]: switches to the bundled
 * OFL Atkinson Hyperlegible Next typeface, expands letter spacing by [LayoutPacks.DYSLEXIA_LETTER_SPACING_EM]
 * relative to the style's font size, and ensures line height is at least
 * [LayoutPacks.DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER] times the font size.
 */
internal fun layoutPackApplyDyslexiaReadingStyle(style: TextStyle): TextStyle {
    val baseSizeSp = if (style.fontSize.isSpecified) style.fontSize.value else 14f
    val expandedLetterSpacingSp = baseSizeSp * LayoutPacks.DYSLEXIA_LETTER_SPACING_EM
    val minLineHeightSp = baseSizeSp * LayoutPacks.DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER
    val resolvedLineHeightSp = if (style.lineHeight.isSpecified) {
        maxOf(style.lineHeight.value, minLineHeightSp)
    } else {
        minLineHeightSp
    }
    return style.copy(
        fontFamily = PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT,
        letterSpacing = expandedLetterSpacingSp.sp,
        lineHeight = resolvedLineHeightSp.sp,
    )
}

internal fun layoutPackTypographyFor(
    pack: LayoutPack,
    largeTypeEnabled: Boolean = false,
    dyslexiaReadingModeEnabled: Boolean = false,
): Typography {
    val base = Typography()
    val df = pack.displayFontFamily
    val bf = pack.bodyFontFamily
    val tracking = pack.headerLetterSpacing.sp
    val hasExplicitTracking = pack.headerLetterSpacing > 0f || pack.navChrome == NavChrome.BRUTALIST
    val labelSmallTracking = pack.headerLetterSpacing.coerceAtMost(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING).sp
    val headlineWeight = when (pack.navChrome) {
        NavChrome.TOP_PIVOT, NavChrome.PSP_XMB -> FontWeight.Light

        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.BRUTALIST,
        NavChrome.CYBERPUNK,
        -> FontWeight.Bold

        NavChrome.BOTTOM_DOCK,
        NavChrome.LEFT_RAIL,
        NavChrome.COMPACT_DOCK,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.LIQUID_GLASS,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.SKEUOMORPH,
        -> FontWeight.SemiBold
    }
    val minMetadataDp = LpLayoutModel.geometryFor(pack.key).minMetadataDp
    val isEditorial = pack.navChrome == NavChrome.BOTTOM_EDITORIAL
    val isTerminal = pack.navChrome == NavChrome.BOTTOM_TERMINAL
    val resolved = if (!largeTypeEnabled) {
        Typography(
            displayLarge = base.displayLarge.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = if (hasExplicitTracking) tracking else base.displayLarge.letterSpacing,
                lineHeight = if (isTerminal) 70.sp else base.displayLarge.lineHeight,
            ),
            displayMedium = base.displayMedium.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = if (hasExplicitTracking) tracking else base.displayMedium.letterSpacing,
                lineHeight = if (isTerminal) 56.sp else base.displayMedium.lineHeight,
            ),
            displaySmall = base.displaySmall.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = if (hasExplicitTracking) tracking else base.displaySmall.letterSpacing,
                lineHeight = if (isTerminal) 44.sp else base.displaySmall.lineHeight,
            ),
            headlineLarge = base.headlineLarge.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = tracking,
                lineHeight = if (isTerminal) 40.sp else base.headlineLarge.lineHeight,
            ),
            headlineMedium = base.headlineMedium.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = tracking,
                lineHeight = if (isTerminal) 35.sp else base.headlineMedium.lineHeight,
            ),
            headlineSmall = base.headlineSmall.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = tracking,
                lineHeight = if (isTerminal) 30.sp else base.headlineSmall.lineHeight,
            ),
            titleLarge = base.titleLarge.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = tracking,
                lineHeight = if (isTerminal) 27.sp else base.titleLarge.lineHeight,
            ),
            titleMedium = base.titleMedium.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = tracking,
                lineHeight = if (isTerminal) 20.sp else base.titleMedium.lineHeight,
            ),
            titleSmall = base.titleSmall.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = tracking,
                lineHeight = if (isTerminal) 18.sp else base.titleSmall.lineHeight,
            ),
            bodyLarge = when {
                isEditorial -> base.bodyLarge.copy(fontFamily = bf, fontSize = 16.sp, lineHeight = 24.sp)
                isTerminal -> base.bodyLarge.copy(fontFamily = bf, lineHeight = 20.sp)
                else -> base.bodyLarge.copy(fontFamily = bf)
            },
            bodyMedium = when {
                isEditorial -> base.bodyMedium.copy(fontFamily = bf, fontSize = 14.sp, lineHeight = 21.sp)
                isTerminal -> base.bodyMedium.copy(fontFamily = bf, lineHeight = 18.sp)
                else -> base.bodyMedium.copy(fontFamily = bf)
            },
            bodySmall = when {
                isEditorial -> base.bodySmall.copy(fontFamily = bf, fontSize = 12.sp, lineHeight = 18.sp)
                isTerminal -> base.bodySmall.copy(fontFamily = bf, lineHeight = 15.sp)
                else -> base.bodySmall.copy(fontFamily = bf)
            },
            labelLarge = base.labelLarge.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = if (hasExplicitTracking) tracking else base.labelLarge.letterSpacing,
                lineHeight = if (isTerminal) 18.sp else base.labelLarge.lineHeight,
            ),
            labelMedium = base.labelMedium.copy(
                fontFamily = bf,
                fontWeight = FontWeight.Medium,
                letterSpacing = if (hasExplicitTracking) tracking else base.labelMedium.letterSpacing,
                lineHeight = if (isTerminal) 15.sp else base.labelMedium.lineHeight,
            ),
            labelSmall = base.labelSmall.copy(
                fontFamily = bf,
                letterSpacing = if (hasExplicitTracking) labelSmallTracking else base.labelSmall.letterSpacing,
                lineHeight = if (isTerminal) 14.sp else base.labelSmall.lineHeight,
            ),
        )
    } else {
        Typography(
            displayLarge = base.displayLarge.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = if (hasExplicitTracking) tracking else base.displayLarge.letterSpacing,
                fontSize = 36.sp,
                lineHeight = 48.sp,
            ),
            displayMedium = base.displayMedium.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = if (hasExplicitTracking) tracking else base.displayMedium.letterSpacing,
                fontSize = 34.sp,
                lineHeight = 46.sp,
            ),
            displaySmall = base.displaySmall.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = if (hasExplicitTracking) tracking else base.displaySmall.letterSpacing,
                fontSize = 32.sp,
                lineHeight = 44.sp,
            ),
            headlineLarge = base.headlineLarge.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = tracking,
                fontSize = 32.sp,
                lineHeight = 44.sp,
            ),
            headlineMedium = base.headlineMedium.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = tracking,
                fontSize = 28.sp,
                lineHeight = 40.sp,
            ),
            headlineSmall = base.headlineSmall.copy(
                fontFamily = df,
                fontWeight = headlineWeight,
                letterSpacing = tracking,
                fontSize = 26.sp,
                lineHeight = 36.sp,
            ),
            titleLarge = base.titleLarge.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = tracking,
                fontSize = if (isEditorial) 26.sp else 22.sp,
                lineHeight = if (isEditorial) 36.sp else 32.sp,
            ),
            titleMedium = base.titleMedium.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = tracking,
                fontSize = 20.sp,
                lineHeight = 28.sp,
            ),
            titleSmall = base.titleSmall.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = tracking,
                fontSize = 18.sp,
                lineHeight = 26.sp,
            ),
            bodyLarge = base.bodyLarge.copy(
                fontFamily = bf,
                fontSize = if (isEditorial) 20.sp else 18.sp,
                lineHeight = if (isEditorial) 32.sp else 29.sp,
            ),
            bodyMedium = base.bodyMedium.copy(fontFamily = bf, fontSize = 18.sp, lineHeight = 29.sp),
            bodySmall = base.bodySmall.copy(fontFamily = bf, fontSize = 16.sp, lineHeight = 26.sp),
            labelLarge = base.labelLarge.copy(
                fontFamily = df,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = if (hasExplicitTracking) tracking else base.labelLarge.letterSpacing,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
            labelMedium = base.labelMedium.copy(
                fontFamily = bf,
                fontWeight = FontWeight.Medium,
                letterSpacing = if (hasExplicitTracking) tracking else base.labelMedium.letterSpacing,
                fontSize = 15.sp,
                lineHeight = if (isEditorial) 24.sp else 22.sp,
            ),
            labelSmall = base.labelSmall.copy(
                fontFamily = bf,
                letterSpacing = if (hasExplicitTracking) labelSmallTracking else base.labelSmall.letterSpacing,
                fontSize = 14.sp,
                lineHeight = 22.sp,
            ),
        )
    }
    val clamped = resolved.clampToMinMetadataDp(minMetadataDp)
    return if (dyslexiaReadingModeEnabled) {
        clamped.copy(
            bodyLarge = layoutPackApplyDyslexiaReadingStyle(clamped.bodyLarge),
            bodyMedium = layoutPackApplyDyslexiaReadingStyle(clamped.bodyMedium),
            bodySmall = layoutPackApplyDyslexiaReadingStyle(clamped.bodySmall),
        )
    } else {
        clamped
    }
}

internal fun layoutPackIsLargeTypeScale(typography: Typography): Boolean = (typography.titleLarge.fontSize.isSp && typography.titleLarge.fontSize.value >= 26f) ||
    (typography.bodyMedium.fontSize.isSp && typography.bodyMedium.fontSize.value >= 18f) ||
    (typography.labelSmall.fontSize.isSp && typography.labelSmall.fontSize.value >= 14f)

/**
 * Resolves the shared editorial masthead title style for [HeadStyle.EDITORIAL] chrome:
 * serif [LayoutPack.bodyFontFamily], [FontWeight.SemiBold], `28.sp` (default) / `32.sp` (Large Type),
 * tight negative tracking (`-0.25.sp`), and `1.12x` line height (`31.36.sp` / `35.84.sp`).
 */
internal fun layoutPackEditorialMastheadTitleStyle(
    pack: LayoutPack,
    typography: Typography,
    largeTypeEnabled: Boolean = layoutPackIsLargeTypeScale(typography),
): TextStyle {
    val fontSize = if (largeTypeEnabled) 32.sp else 28.sp
    return typography.titleLarge.copy(
        fontFamily = pack.bodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = fontSize,
        letterSpacing = (-0.25f).sp,
        lineHeight = (fontSize.value * 1.12f).sp,
    )
}

/**
 * Resolves the shared editorial masthead subtitle style for [HeadStyle.EDITORIAL] chrome:
 * serif [LayoutPack.bodyFontFamily], `12.sp` (default) / `15.sp` (Large Type), `0.sp` letter spacing,
 * and at least `1.5x` line height (`18.sp` / `22.5.sp`).
 */
internal fun layoutPackEditorialMastheadSubtitleStyle(
    pack: LayoutPack,
    typography: Typography,
    largeTypeEnabled: Boolean = layoutPackIsLargeTypeScale(typography),
): TextStyle {
    val base = typography.labelSmall
    val fontSize = if (largeTypeEnabled) 15.sp else 12.sp
    val baseLineHeightSp = if (base.lineHeight.isSp) base.lineHeight.value else 0f
    return base.copy(
        fontFamily = pack.bodyFontFamily,
        fontSize = fontSize,
        letterSpacing = 0.sp,
        lineHeight = maxOf(baseLineHeightSp, fontSize.value * 1.5f).sp,
    )
}

/**
 * Clamps a metadata font [size] up to [minMetadataDp] (in `sp`) when [minMetadataDp] is positive.
 * Returns [size] unchanged when [minMetadataDp] <= 0, [size] is not in `sp`, or [size] already
 * meets the floor.
 */
fun clampMetadataFontSize(size: TextUnit, minMetadataDp: Int): TextUnit {
    if (minMetadataDp <= 0 || !size.isSp) return size
    val floor = minMetadataDp.toFloat()
    return if (size.value < floor) floor.sp else size
}

/**
 * Scales [lineHeight] proportionally when [fontSize] is raised to [minMetadataDp] (in `sp`),
 * preventing vertical clipping on monospaced lines. Returns [lineHeight] unchanged when no
 * clamping applies.
 */
fun clampMetadataLineHeight(
    fontSize: TextUnit,
    lineHeight: TextUnit,
    minMetadataDp: Int,
): TextUnit {
    if (minMetadataDp <= 0 || !fontSize.isSp || !lineHeight.isSp) return lineHeight
    val floor = minMetadataDp.toFloat()
    if (fontSize.value <= 0f || fontSize.value >= floor) return lineHeight
    return (lineHeight.value * (floor / fontSize.value)).sp
}

private fun TextStyle.clampToMinMetadataDp(minMetadataDp: Int): TextStyle {
    val clampedFontSize = clampMetadataFontSize(fontSize, minMetadataDp)
    if (clampedFontSize == fontSize) return this
    return copy(
        fontSize = clampedFontSize,
        lineHeight = clampMetadataLineHeight(fontSize, lineHeight, minMetadataDp),
    )
}

private fun Typography.clampToMinMetadataDp(minMetadataDp: Int): Typography {
    if (minMetadataDp <= 0) return this
    return Typography(
        displayLarge = displayLarge.clampToMinMetadataDp(minMetadataDp),
        displayMedium = displayMedium.clampToMinMetadataDp(minMetadataDp),
        displaySmall = displaySmall.clampToMinMetadataDp(minMetadataDp),
        headlineLarge = headlineLarge.clampToMinMetadataDp(minMetadataDp),
        headlineMedium = headlineMedium.clampToMinMetadataDp(minMetadataDp),
        headlineSmall = headlineSmall.clampToMinMetadataDp(minMetadataDp),
        titleLarge = titleLarge.clampToMinMetadataDp(minMetadataDp),
        titleMedium = titleMedium.clampToMinMetadataDp(minMetadataDp),
        titleSmall = titleSmall.clampToMinMetadataDp(minMetadataDp),
        bodyLarge = bodyLarge.clampToMinMetadataDp(minMetadataDp),
        bodyMedium = bodyMedium.clampToMinMetadataDp(minMetadataDp),
        bodySmall = bodySmall.clampToMinMetadataDp(minMetadataDp),
        labelLarge = labelLarge.clampToMinMetadataDp(minMetadataDp),
        labelMedium = labelMedium.clampToMinMetadataDp(minMetadataDp),
        labelSmall = labelSmall.clampToMinMetadataDp(minMetadataDp),
    )
}
