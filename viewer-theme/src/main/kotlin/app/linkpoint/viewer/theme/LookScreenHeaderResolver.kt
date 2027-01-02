package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Semantic divider treatment for [ScreenHeaderStyle] and tool panel headers driven by
 * [LayoutLook.head] (`HeadStyle`) and [LayoutLook.card].
 */
@Immutable
enum class ScreenHeaderDividerStyle {
    NONE,
    SINGLE,
    DOUBLE_EDITORIAL,
    ART_DECO_RULE,
    STARGATE_TACTICAL_RULE,
    PIP_BOY_TELEMETRY_RULE,
}

/**
 * Semantic title casing transform for [ScreenHeaderStyle] and tool panel headers.
 */
@Immutable
enum class ScreenHeaderCasing {
    NONE,
    UPPERCASE,
    LOWERCASE,
    TERMINAL_BRACKET,
    ;

    fun format(raw: String): String = when (this) {
        NONE -> raw
        UPPERCASE -> raw.uppercase()
        LOWERCASE -> raw.lowercase()
        TERMINAL_BRACKET -> "[ ${raw.uppercase()} ]"
    }
}

/**
 * Semantic subtitle presentation treatment for [ScreenHeaderStyle].
 */
@Immutable
enum class ScreenHeaderSubtitlePresentation {
    INLINE,
    RECESSED_STRIP,
    SUNKEN_LED_WELL,
}

/**
 * Semantic bevel treatment for [ScreenHeaderStyle] driven by [LookResolver.isSharpBevel] and
 * [LookResolver.effectiveSurfaceTreatment].
 */
@Immutable
enum class ScreenHeaderBevelStyle {
    NONE,
    SHARP_RETRO,
    ROUNDED_TACTILE,
}

/**
 * Resolved semantic styling tokens for a screen header bar, driven by [LayoutPack.look]
 * (`HeadStyle` + `CardStyle`) and WCAG AA contrast checks via [LookResolver.headerColorsFor]
 * and [ColorContrast].
 */
@Immutable
data class ScreenHeaderStyle(
    val headStyle: HeadStyle,
    val titleStyle: TextStyle,
    val compactTitleStyle: TextStyle,
    val subtitleStyle: TextStyle,
    val titleCasing: ScreenHeaderCasing,
    val containerColor: Color,
    val opaqueReferenceBackground: Color,
    val contentColor: Color,
    val subtitleColor: Color,
    val accentBandColor: Color,
    val dividerStyle: ScreenHeaderDividerStyle,
    val dividerColor: Color,
    val dividerThickness: Dp,
    val showTopRule: Boolean,
    val showSweepEndcaps: Boolean,
    val useRaisedBevel: Boolean,
    val bevelStyle: ScreenHeaderBevelStyle = if (useRaisedBevel) {
        ScreenHeaderBevelStyle.SHARP_RETRO
    } else {
        ScreenHeaderBevelStyle.NONE
    },
    val subtitlePresentation: ScreenHeaderSubtitlePresentation = ScreenHeaderSubtitlePresentation.INLINE,
    val subtitleContainerColor: Color = opaqueReferenceBackground,
    val useFrostedBackdrop: Boolean = false,
    val frostedBackdropBlurRadiusDp: Float = 0f,
    val showLeadingDotIndicator: Boolean = false,
    val leadingDotColor: Color = accentBandColor,
    val useRoundedBorderedBackButton: Boolean = false,
    val backButtonCornerRadius: Dp = 8.dp,
    val backButtonContainerColor: Color = Color.Transparent,
    val backButtonBorderColor: Color = Color.Transparent,
) {
    fun formatTitle(raw: String): String = titleCasing.format(raw)
}

/**
 * Shared [HeadStyle] -> [ScreenHeaderDividerStyle] mapping used by both [resolveScreenHeaderStyle]
 * and `ThemedToolPanelChromeStyle` so screen headers and tool panel headers stay in sync.
 */
fun resolveHeadStyleDivider(layout: LayoutPack): ScreenHeaderDividerStyle {
    val look = layout.look
    return when {
        layout.navChrome == NavChrome.BOTTOM_EDITORIAL ||
            look.head == HeadStyle.EDITORIAL -> ScreenHeaderDividerStyle.DOUBLE_EDITORIAL

        look.head == HeadStyle.RULE -> ScreenHeaderDividerStyle.ART_DECO_RULE

        layout.navChrome == NavChrome.STARGATE_COMMAND -> ScreenHeaderDividerStyle.STARGATE_TACTICAL_RULE

        layout.navChrome == NavChrome.PIP_BOY -> ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE

        look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER -> ScreenHeaderDividerStyle.NONE

        look.head == HeadStyle.TITLEBAR -> ScreenHeaderDividerStyle.NONE

        look.card == CardStyle.FLAT || look.card == CardStyle.TONAL -> ScreenHeaderDividerStyle.NONE

        else -> ScreenHeaderDividerStyle.SINGLE
    }
}

/**
 * Shared [HeadStyle] -> title [TextStyle] mapping used by both [resolveScreenHeaderStyle]
 * and `ThemedToolPanelChromeStyle`.
 */
fun resolveHeadStyleTitleTypography(
    layout: LayoutPack,
    typography: Typography,
    lcarsSweepTitleLetterSpacing: TextUnit = LookResolver.lcarsTokensFor(layout).sweepTitleLetterSpacing,
): TextStyle {
    val look = layout.look
    val chromeProfile = resolveChromeProfile(layout)
    if (layout.navChrome == NavChrome.PSP_XMB) {
        return typography.titleSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = layout.headerLetterSpacing.sp,
        )
    }
    return when (look.head) {
        HeadStyle.SWEEP -> typography.labelLarge.copy(
            letterSpacing = if (look.card == CardStyle.CAP) {
                lcarsSweepTitleLetterSpacing
            } else {
                layout.headerLetterSpacing.sp
            },
            fontWeight = FontWeight.Bold,
        )

        HeadStyle.TITLEBAR -> typography.labelLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = layout.headerLetterSpacing.sp,
        )

        HeadStyle.PIVOT -> typography.headlineSmall.copy(
            fontWeight = FontWeight.Light,
            letterSpacing = layout.headerLetterSpacing.sp,
        )

        HeadStyle.EDITORIAL -> LayoutPacks.editorialMastheadTitleStyle(layout, typography)

        HeadStyle.RULE -> typography.labelLarge.copy(
            letterSpacing = layout.headerLetterSpacing.sp,
        )

        HeadStyle.STACK -> when {
            layout.navChrome == NavChrome.WINAMP_CLASSIC -> typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = layout.headerLetterSpacing.sp,
            )

            chromeProfile == ChromeProfile.TERMINAL_CRT || chromeProfile == ChromeProfile.BRUTALIST ->
                typography.labelLarge.copy(letterSpacing = layout.headerLetterSpacing.sp)

            look.card == CardStyle.TONAL -> typography.titleMedium.copy(fontWeight = FontWeight.Bold)

            layout.navChrome == NavChrome.ORBITAL_HUD -> typography.titleSmall.copy(letterSpacing = 1.1.sp)

            layout.navChrome == NavChrome.COMPACT_DOCK || layout.navChrome == NavChrome.MAC_AQUA ->
                typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)

            layout.navChrome == NavChrome.SWISS_GRID -> typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = layout.headerLetterSpacing.sp,
            )

            else -> typography.titleMedium
        }
    }
}

/**
 * Shared [HeadStyle] -> subtitle [TextStyle] mapping used by both [resolveScreenHeaderStyle]
 * and `ThemedToolPanelChromeStyle`.
 */
fun resolveHeadStyleSubtitleTypography(
    layout: LayoutPack,
    typography: Typography,
    useEditorialMastheadStyle: Boolean = false,
    lcarsSubtitleLetterSpacing: TextUnit = TextUnit.Unspecified,
): TextStyle {
    val look = layout.look
    return when {
        look.head == HeadStyle.EDITORIAL -> if (useEditorialMastheadStyle) {
            LayoutPacks.editorialMastheadSubtitleStyle(layout, typography)
        } else {
            typography.bodySmall.copy(fontFamily = layout.bodyFontFamily)
        }

        look.head == HeadStyle.RULE -> typography.labelSmall.copy(letterSpacing = 0.16.em)

        look.card == CardStyle.CAP && lcarsSubtitleLetterSpacing != TextUnit.Unspecified ->
            typography.labelSmall.copy(letterSpacing = lcarsSubtitleLetterSpacing)

        else -> typography.labelSmall
    }
}

/**
 * Shared [HeadStyle] -> title casing transform used by both [resolveScreenHeaderStyle]
 * and `ThemedToolPanelChromeStyle`.
 */
fun resolveHeadStyleTitleCasing(layout: LayoutPack): ScreenHeaderCasing {
    val look = layout.look
    val chromeProfile = resolveChromeProfile(layout)
    return when {
        look.card == CardStyle.FLAT -> ScreenHeaderCasing.LOWERCASE
        chromeProfile == ChromeProfile.TERMINAL_CRT -> ScreenHeaderCasing.TERMINAL_BRACKET
        layout.uppercaseHeaders -> ScreenHeaderCasing.UPPERCASE
        else -> ScreenHeaderCasing.NONE
    }
}

/**
 * Resolves a complete, WCAG AA contrast-verified [ScreenHeaderStyle] for [layout] from
 * [LayoutLook.head] (`HeadStyle`) and [LayoutLook.card].
 */
fun resolveScreenHeaderStyle(
    layout: LayoutPack,
    colorScheme: ColorScheme,
    typography: Typography,
    accentColor: Color = colorScheme.primary,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): ScreenHeaderStyle {
    val look = layout.look
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = if (highContrast) {
        LookResolver.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME
    }

    val (resolvedFg, resolvedBg) = resolveHeaderColors(
        layout = layout,
        accentColor = accentColor,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = highContrast,
    )

    val isPspXmb = layout.navChrome == NavChrome.PSP_XMB
    val useFrostedBackdrop = isPspXmb && !highContrast
    val pspFrostedEnvelope = if (useFrostedBackdrop) {
        pspXmbFrostedHeaderCompositeEnvelope(
            colorScheme = colorScheme,
            extra = extra,
            minTextContrast = textFloor,
        )
    } else {
        emptyList()
    }

    val rawContainerColor = when (look.head) {
        HeadStyle.EDITORIAL -> colorScheme.surface
        else -> resolvedBg
    }
    val rawOpaqueRefBg = rawContainerColor.copy(alpha = 1f)
    val initialFg = when {
        look.head == HeadStyle.EDITORIAL ->
            ColorContrast.ensureMinContrast(colorScheme.onSurface, rawOpaqueRefBg, textFloor)

        pspFrostedEnvelope.isNotEmpty() ->
            ColorContrast.ensureMinContrastAgainstAll(resolvedFg, pspFrostedEnvelope, textFloor)

        else ->
            ColorContrast.ensureMinContrast(resolvedFg, rawOpaqueRefBg, textFloor)
    }
    val canMeetFloorOnRawBg = ColorContrast.contrastRatio(initialFg, rawOpaqueRefBg) >= textFloor - 0.05
    val containerColor = if (highContrast && !canMeetFloorOnRawBg) {
        colorScheme.surface
    } else {
        rawContainerColor
    }
    val opaqueRefBg = containerColor.copy(alpha = 1f)
    val contentColor = if (containerColor == rawContainerColor) {
        initialFg
    } else {
        ColorContrast.ensureMinContrast(colorScheme.onSurface, opaqueRefBg, textFloor)
    }

    val subtitlePresentation = when {
        layout.navChrome == NavChrome.WINAMP_CLASSIC -> ScreenHeaderSubtitlePresentation.SUNKEN_LED_WELL
        look.head == HeadStyle.TITLEBAR -> ScreenHeaderSubtitlePresentation.RECESSED_STRIP
        else -> ScreenHeaderSubtitlePresentation.INLINE
    }
    val subtitleContainerColor = when (subtitlePresentation) {
        ScreenHeaderSubtitlePresentation.SUNKEN_LED_WELL -> colorScheme.background
        ScreenHeaderSubtitlePresentation.RECESSED_STRIP -> colorScheme.surfaceContainerHigh
        ScreenHeaderSubtitlePresentation.INLINE -> opaqueRefBg
    }
    val opaqueSubtitleRefBg = subtitleContainerColor.copy(alpha = 1f)
    val rawSubtitleColor = when {
        subtitlePresentation == ScreenHeaderSubtitlePresentation.SUNKEN_LED_WELL ->
            extra?.ok ?: colorScheme.onSurfaceVariant

        subtitlePresentation == ScreenHeaderSubtitlePresentation.RECESSED_STRIP ->
            colorScheme.onSurfaceVariant

        look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER -> contentColor

        else -> colorScheme.onSurfaceVariant
    }
    val subtitleColor = if (pspFrostedEnvelope.isNotEmpty() && subtitlePresentation == ScreenHeaderSubtitlePresentation.INLINE) {
        ColorContrast.ensureMinContrastAgainstAll(rawSubtitleColor, pspFrostedEnvelope, textFloor)
    } else {
        ColorContrast.ensureMinContrast(rawSubtitleColor, opaqueSubtitleRefBg, textFloor)
    }

    val lcarsSweepSpacing = if (layout.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
        lcars.sweepTitleLetterSpacing
    } else {
        layout.headerLetterSpacing.sp
    }
    val baseTitleStyle = resolveHeadStyleTitleTypography(
        layout = layout,
        typography = typography,
        lcarsSweepTitleLetterSpacing = lcarsSweepSpacing,
    )
    val titleStyle = if (look.head == HeadStyle.STACK && layout.navChrome == NavChrome.M3_EXPRESSIVE) {
        typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    } else {
        baseTitleStyle
    }
    val compactTitleStyle = when {
        isPspXmb -> titleStyle

        look.head == HeadStyle.PIVOT -> typography.titleMedium.copy(
            fontWeight = FontWeight.Light,
            letterSpacing = layout.headerLetterSpacing.sp,
        )

        look.head == HeadStyle.EDITORIAL -> typography.titleMedium.copy(
            fontFamily = layout.bodyFontFamily,
            fontWeight = FontWeight.SemiBold,
        )

        look.head == HeadStyle.RULE -> titleStyle.copy(
            letterSpacing = 0.08.em,
        )

        look.head == HeadStyle.STACK -> if (titleStyle.fontSize.isSp &&
            typography.titleMedium.fontSize.isSp &&
            titleStyle.fontSize <= typography.titleMedium.fontSize
        ) {
            titleStyle
        } else {
            typography.titleMedium.copy(
                fontWeight = titleStyle.fontWeight,
                letterSpacing = titleStyle.letterSpacing,
            )
        }

        else -> titleStyle
    }

    val subtitleStyle = resolveHeadStyleSubtitleTypography(
        layout = layout,
        typography = typography,
    )

    // Art Deco RULE headers draw ArtDecoRuleHeaderDivider at the top (when showTopRule is true)
    // and a single contrast-verified outlineVariant hairline at the bottom, while tool panels keep
    // PanelDividerStyle.ART_DECO_RULE via resolveHeadStyleDivider(layout).
    val dividerStyle = if (look.head == HeadStyle.RULE) {
        ScreenHeaderDividerStyle.SINGLE
    } else {
        resolveHeadStyleDivider(layout)
    }
    val rawDividerColor = when (dividerStyle) {
        ScreenHeaderDividerStyle.DOUBLE_EDITORIAL -> colorScheme.onSurface
        ScreenHeaderDividerStyle.ART_DECO_RULE -> accentColor
        ScreenHeaderDividerStyle.STARGATE_TACTICAL_RULE -> accentColor
        ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE -> accentColor
        ScreenHeaderDividerStyle.SINGLE -> colorScheme.outlineVariant
        ScreenHeaderDividerStyle.NONE -> Color.Transparent
    }
    val dividerColor = when {
        dividerStyle == ScreenHeaderDividerStyle.NONE -> Color.Transparent

        pspFrostedEnvelope.isNotEmpty() ->
            ColorContrast.ensureMinContrastAgainstAll(rawDividerColor, pspFrostedEnvelope, chromeFloor)

        else ->
            ColorContrast.ensureMinContrast(rawDividerColor, opaqueRefBg, chromeFloor)
    }
    val dividerThickness = if (highContrast) {
        layout.borderWidth.coerceAtLeast(2.dp)
    } else {
        layout.borderWidth.coerceAtLeast(1.dp)
    }

    val accentBandColor = ColorContrast.ensureMinContrast(accentColor, colorScheme.surface, chromeFloor)
    val leadingDotColor = when {
        !isPspXmb -> accentBandColor

        pspFrostedEnvelope.isNotEmpty() ->
            ColorContrast.ensureMinContrastAgainstAll(accentColor, pspFrostedEnvelope, chromeFloor)

        else ->
            ColorContrast.ensureMinContrast(accentColor, opaqueRefBg, chromeFloor)
    }
    val pspIsLight = extra?.isLight ?: ColorContrast.isLightSurface(opaqueRefBg)
    val backButtonContainerColor = when {
        !isPspXmb -> Color.Transparent
        highContrast -> colorScheme.surfaceContainer
        pspIsLight -> colorScheme.onSurface.copy(alpha = 0.06f)
        else -> colorScheme.onSurface.copy(alpha = 0.08f)
    }
    val backButtonBorderColor = when {
        !isPspXmb -> Color.Transparent

        pspFrostedEnvelope.isNotEmpty() ->
            ColorContrast.ensureMinContrastAgainstAll(colorScheme.outlineVariant, pspFrostedEnvelope, chromeFloor)

        else ->
            ColorContrast.ensureMinContrast(
                if (highContrast) colorScheme.outline else colorScheme.outlineVariant,
                opaqueRefBg,
                chromeFloor,
            )
    }

    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val bevelStyle = when {
        isSharpBevel -> ScreenHeaderBevelStyle.SHARP_RETRO

        !highContrast &&
            LookResolver.effectiveSurfaceTreatment(layout, highContrast) == SurfaceTreatment.BEVEL ->
            ScreenHeaderBevelStyle.ROUNDED_TACTILE

        else -> ScreenHeaderBevelStyle.NONE
    }

    return ScreenHeaderStyle(
        headStyle = look.head,
        titleStyle = titleStyle,
        compactTitleStyle = compactTitleStyle,
        subtitleStyle = subtitleStyle,
        titleCasing = resolveHeadStyleTitleCasing(layout),
        containerColor = containerColor,
        opaqueReferenceBackground = opaqueRefBg,
        contentColor = contentColor,
        subtitleColor = subtitleColor,
        accentBandColor = accentBandColor,
        dividerStyle = dividerStyle,
        dividerColor = dividerColor,
        dividerThickness = dividerThickness,
        showTopRule = look.head == HeadStyle.RULE,
        showSweepEndcaps = look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER,
        useRaisedBevel = isSharpBevel,
        bevelStyle = bevelStyle,
        subtitlePresentation = subtitlePresentation,
        subtitleContainerColor = subtitleContainerColor,
        useFrostedBackdrop = useFrostedBackdrop,
        frostedBackdropBlurRadiusDp = if (useFrostedBackdrop) 12f else 0f,
        showLeadingDotIndicator = isPspXmb,
        leadingDotColor = leadingDotColor,
        useRoundedBorderedBackButton = isPspXmb,
        backButtonCornerRadius = if (isPspXmb) layout.cornerSmall else 8.dp,
        backButtonContainerColor = backButtonContainerColor,
        backButtonBorderColor = backButtonBorderColor,
    )
}
