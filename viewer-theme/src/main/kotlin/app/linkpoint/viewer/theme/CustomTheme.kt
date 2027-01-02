@file:Suppress("ktlint:standard:filename")

package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Rendered-aware contrast audit result distinguishing true rendered contrast failures
 * from user-edited raw color pairs that runtime clamping adjusts.
 */
data class ThemeContrastAuditResult(
    val renderedWarnings: List<ThemeContrastWarning> = emptyList(),
    val adjustedUserEditWarnings: List<ThemeContrastWarning> = emptyList(),
) {
    val allWarnings: List<ThemeContrastWarning>
        get() = renderedWarnings + adjustedUserEditWarnings

    val isEmpty: Boolean
        get() = renderedWarnings.isEmpty() && adjustedUserEditWarnings.isEmpty()
}

/**
 * Compose/Palette extension layer over [CustomThemeJsonCodec].
 */
object CustomThemeCodec {
    const val SCHEMA_VERSION: Int = CustomThemeJsonCodec.SCHEMA_VERSION
    const val MAX_THEME_FILE_SIZE: Int = CustomThemeJsonCodec.MAX_THEME_FILE_SIZE
    const val MAX_THEME_NAME_LENGTH: Int = CustomThemeJsonCodec.MAX_THEME_NAME_LENGTH
    const val DEFAULT_THEME_NAME: String = CustomThemeJsonCodec.DEFAULT_THEME_NAME
    const val CONTRAST_AA_MIN: Double = ColorContrast.WCAG_AA_TEXT
    const val SHARE_LINK_PREFIX: String = CustomThemeJsonCodec.SHARE_LINK_PREFIX
    val OPTIONAL_THEME_TOKENS: Set<String> get() = CustomThemeJsonCodec.OPTIONAL_THEME_TOKENS
    val EDITABLE_THEME_TOKENS: List<EditableThemeToken> get() = CustomThemeJsonCodec.EDITABLE_THEME_TOKENS

    val CUSTOM_THEME_CONTRAST_PAIRS: List<ThemeContrastPair> = listOf(
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_BG), "ink", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_SURF), "ink", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_SURF2), "ink", "surf2"),
        ThemeContrastPair(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_SURFACE_CONTAINER_LOW),
            "ink",
            "surfaceContainerLow",
        ),
        ThemeContrastPair(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_SURFACE_CONTAINER),
            "ink",
            "surfaceContainer",
        ),
        ThemeContrastPair(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_SURFACE_CONTAINER_HIGH),
            "ink",
            "surfaceContainerHigh",
        ),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK_PRIC), "onpriC", "priC"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK2_BG), "ink2", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK2_SURF), "ink2", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK2_SURF2), "ink2", "surf2"),
        ThemeContrastPair(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK2_SURFACE_CONTAINER_LOW),
            "ink2",
            "surfaceContainerLow",
        ),
        ThemeContrastPair(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK2_SURFACE_CONTAINER),
            "ink2",
            "surfaceContainer",
        ),
        ThemeContrastPair(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_INK2_SURFACE_CONTAINER_HIGH),
            "ink2",
            "surfaceContainerHigh",
        ),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_MUTED_BG), "muted", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_MUTED_SURF), "muted", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_MUTED_SURF2), "muted", "surf2"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_PRI_BG), "pri", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_PRI_SURF), "pri", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_SEC_BG), "sec", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_SEC_SURF), "sec", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_SEC2_BG), "sec2", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_SEC2_SURF), "sec2", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_OK_BG), "ok", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_OK_SURF), "ok", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_OK_SURF2), "ok", "surf2"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_WARN_BG), "warn", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_WARN_SURF), "warn", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_WARN_SURF2), "warn", "surf2"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_ERR_BG), "err", "bg"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_ERR_SURF), "err", "surf"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_ERR_SURF2), "err", "surf2"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_ONOK_OK), "onok", "ok"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_ONWARN_WARN), "onwarn", "warn"),
        ThemeContrastPair(ViewerResourceBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_CONTRAST_ONERR_ERR), "onerr", "err"),
    )

    fun normalizeHexColor(hex: String): String = CustomThemeJsonCodec.normalizeHexColor(hex)
    fun isValidHexColor(hex: String): Boolean = CustomThemeJsonCodec.isValidHexColor(hex)
    fun parseHexToArgbLong(hex: String): Long? = CustomThemeJsonCodec.parseHexToArgbLong(hex)
    fun parseHexToColor(hex: String): Color? = parseHexToArgbLong(hex)?.let(::Color)
    fun argbLongToHex(argb: Long): String = CustomThemeJsonCodec.argbLongToHex(argb)

    /** Formats a Compose [Color] as uppercase `#RRGGBB`. */
    fun colorToHex(color: Color): String {
        val r = (color.red.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val g = (color.green.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val b = (color.blue.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    }

    private fun colorToArgbLong(color: Color): Long {
        val r = (color.red.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toLong()
        val g = (color.green.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toLong()
        val b = (color.blue.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toLong()
        return 0xFF000000L or (r shl 16) or (g shl 8) or b
    }

    fun normalizeThemeName(raw: String?, localizedDefaultName: String = DEFAULT_THEME_NAME): String = CustomThemeJsonCodec.normalizeThemeName(raw, localizedDefaultName)
    fun validateThemeJson(rawJson: String, maxBytes: Int = MAX_THEME_FILE_SIZE, localizedDefaultName: String = DEFAULT_THEME_NAME): ThemeValidationResult = CustomThemeJsonCodec.validateThemeJson(rawJson, maxBytes, localizedDefaultName)
    fun toJsonString(theme: CustomTheme, pretty: Boolean = true, localizedDefaultName: String = DEFAULT_THEME_NAME): String = CustomThemeJsonCodec.toJsonString(theme, pretty, localizedDefaultName)
    fun parsePersistedOrNull(rawJson: String?, localizedDefaultName: String = DEFAULT_THEME_NAME): CustomTheme? = CustomThemeJsonCodec.parsePersistedOrNull(rawJson, localizedDefaultName)
    fun encodeSharedTheme(theme: CustomTheme, localizedDefaultName: String = DEFAULT_THEME_NAME): String = CustomThemeJsonCodec.encodeSharedTheme(theme, localizedDefaultName)
    fun encodeShareLink(theme: CustomTheme): String = CustomThemeJsonCodec.encodeShareLink(theme)
    fun decodeSharedTheme(value: String?): CustomTheme? = CustomThemeJsonCodec.decodeSharedTheme(value)
    fun exportFileName(theme: CustomTheme): String = CustomThemeJsonCodec.exportFileName(theme)

    /**
     * Resolves all 15 editable token `#RRGGBB` hex values from a base [PaletteDef],
     * deriving AA-compliant defaults for optional tokens (`onerr`, `onok`, `onwarn`, `muted`)
     * when not explicitly stored in `palette.c`.
     */
    fun fallbackColorsForPalette(palette: PaletteDef): Map<String, String> {
        val bg = Color(palette.c.getValue("bg"))
        val surf = Color(palette.c.getValue("surf"))
        val surf2 = Color(palette.surfaceContainerHigh ?: palette.c.getValue("surf2"))
        val ink = Color(palette.c.getValue("ink"))
        val ink2 = Color(palette.c.getValue("ink2"))
        val ok = Color(palette.c.getValue("ok"))
        val warn = Color(palette.c.getValue("warn"))
        val err = Color(palette.c.getValue("err"))

        val derivedOnErr = palette.c["onerr"]?.let(::Color)
            ?: ColorContrast.bestOnColor(
                container = err,
                preferred = if (palette.light) Color.White else bg,
                alternate = ink,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
        val derivedOnOk = palette.c["onok"]?.let(::Color)
            ?: ColorContrast.bestOnColor(
                container = ok,
                preferred = bg,
                alternate = ink,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
        val derivedOnWarn = palette.c["onwarn"]?.let(::Color)
            ?: ColorContrast.bestOnColor(
                container = warn,
                preferred = bg,
                alternate = ink,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
        val derivedMuted = palette.c["muted"]?.let(::Color)
            ?: ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(ink2, surf, 0.20f),
                backgrounds = listOf(bg, surf, surf2),
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )

        val result = LinkedHashMap<String, String>(EDITABLE_THEME_TOKENS.size)
        for (token in EDITABLE_THEME_TOKENS) {
            val hex = when (token.key) {
                "onerr" -> colorToHex(derivedOnErr)
                "onok" -> colorToHex(derivedOnOk)
                "onwarn" -> colorToHex(derivedOnWarn)
                "muted" -> colorToHex(derivedMuted)
                else -> palette.c[token.key]?.let(::argbLongToHex) ?: colorToHex(ink)
            }
            result[token.key] = hex
        }
        return result
    }

    /** Seeds a [CustomTheme] from a built-in [PaletteDef]. */
    fun themeFromPalette(
        palette: PaletteDef,
        name: String = palette.name,
        active: Boolean = false,
    ): CustomTheme = CustomTheme(
        version = SCHEMA_VERSION,
        active = active,
        name = normalizeThemeName(name),
        colors = fallbackColorsForPalette(palette),
    )

    /**
     * Converts a resolved dynamic Material You [ColorScheme] and [LinkpointColors] pair into a
     * [PaletteDef] carrying all 27 color tokens (15 [EDITABLE_THEME_TOKENS] plus all 12
     * non-editable roles), tonal surface containers, and all 12 [PaletteColorSchemeOverrides]
     * roles while preserving [Palettes.MATERIAL_YOU_KEY], [Palettes.MATERIAL_YOU]'s display name,
     * and polarity (`light = !darkTheme`).
     */
    fun paletteFromDynamicColors(
        scheme: ColorScheme,
        extra: LinkpointColors,
        darkTheme: Boolean,
    ): PaletteDef {
        val baseline = Palettes.dynamicFallbackFor(darkTheme = darkTheme)
        val colors = LinkedHashMap<String, Long>(baseline.c.size + EDITABLE_THEME_TOKENS.size).apply {
            putAll(baseline.c)
            put("pri", colorToArgbLong(scheme.primary))
            put("onpri", colorToArgbLong(scheme.onPrimary))
            put("priC", colorToArgbLong(scheme.primaryContainer))
            put("onpriC", colorToArgbLong(scheme.onPrimaryContainer))
            put("sec", colorToArgbLong(scheme.secondary))
            put("onsec", colorToArgbLong(scheme.onSecondary))
            put("sec2", colorToArgbLong(scheme.tertiary))
            put("bdg", colorToArgbLong(extra.badge))
            put("onbdg", colorToArgbLong(extra.onBadge))
            put("info", colorToArgbLong(extra.info))
            put("outv", colorToArgbLong(scheme.outlineVariant))
            put("bg", colorToArgbLong(scheme.background))
            put("surf", colorToArgbLong(scheme.surface))
            put("surf2", colorToArgbLong(scheme.surfaceContainerHigh))
            put("ink", colorToArgbLong(scheme.onSurface))
            put("ink2", colorToArgbLong(scheme.onSurfaceVariant))
            put("ok", colorToArgbLong(extra.ok))
            put("warn", colorToArgbLong(extra.warn))
            put("err", colorToArgbLong(scheme.error))
            put("onerr", colorToArgbLong(scheme.onError))
            put("onok", colorToArgbLong(extra.onOk))
            put("onwarn", colorToArgbLong(extra.onWarn))
            put("muted", colorToArgbLong(extra.mutedOnSurface))
            put("sky1", colorToArgbLong(extra.sky1))
            put("sky2", colorToArgbLong(extra.sky2))
            put("gnd", colorToArgbLong(extra.ground))
            put("gnd2", colorToArgbLong(extra.ground2))
        }
        return PaletteDef(
            key = Palettes.MATERIAL_YOU_KEY,
            name = Palettes.MATERIAL_YOU.name,
            light = !darkTheme,
            note = Palettes.MATERIAL_YOU.note,
            c = colors,
            surfaceDim = colorToArgbLong(scheme.surfaceDim),
            surfaceContainerLowest = colorToArgbLong(scheme.surfaceContainerLowest),
            surfaceContainerLow = colorToArgbLong(scheme.surfaceContainerLow),
            surfaceContainer = colorToArgbLong(scheme.surfaceContainer),
            surfaceContainerHigh = colorToArgbLong(scheme.surfaceContainerHigh),
            surfaceContainerHighest = colorToArgbLong(scheme.surfaceContainerHighest),
            surfaceBright = colorToArgbLong(scheme.surfaceBright),
            effects = baseline.effects,
            desktopAdaptation = baseline.desktopAdaptation,
            colorScheme = PaletteColorSchemeOverrides(
                secondaryContainer = colorToArgbLong(scheme.secondaryContainer),
                onSecondaryContainer = colorToArgbLong(scheme.onSecondaryContainer),
                onTertiary = colorToArgbLong(scheme.onTertiary),
                tertiaryContainer = colorToArgbLong(scheme.tertiaryContainer),
                onTertiaryContainer = colorToArgbLong(scheme.onTertiaryContainer),
                errorContainer = colorToArgbLong(scheme.errorContainer),
                onErrorContainer = colorToArgbLong(scheme.onErrorContainer),
                surfaceVariant = colorToArgbLong(scheme.surfaceVariant),
                outline = colorToArgbLong(scheme.outline),
                inverseSurface = colorToArgbLong(scheme.inverseSurface),
                inverseOnSurface = colorToArgbLong(scheme.inverseOnSurface),
                inversePrimary = colorToArgbLong(scheme.inversePrimary),
            ),
        )
    }

    /**
     * Infers light polarity by comparing foreground [ink] luminance against [surf] and [bg]
     * luminance, falling back to [fallbackLight] when ink/surface polarity is ambiguous or
     * [ink] is unavailable.
     */
    fun inferLightPolarity(
        bg: Color,
        surf: Color,
        ink: Color?,
        fallbackLight: Boolean? = null,
    ): Boolean {
        val bgLum = ColorContrast.relativeLuminance(bg)
        val surfLum = ColorContrast.relativeLuminance(surf)
        if (ink != null) {
            val inkLum = ColorContrast.relativeLuminance(ink)
            val darkerThanBoth = inkLum < surfLum && inkLum < bgLum
            val lighterThanBoth = inkLum > surfLum && inkLum > bgLum
            if (darkerThanBoth) return true
            if (lighterThanBoth) return false
            if (fallbackLight != null) return fallbackLight
            val surfaceMidLum = (bgLum + surfLum) / 2.0
            if (inkLum != surfaceMidLum) return inkLum < surfaceMidLum
        }
        return fallbackLight ?: (surfLum >= 0.5)
    }

    /**
     * Derives Material 3 tonal surface container tokens (`surfaceDim` through `surfaceBright`)
     * plus `priC`, `onpriC`, and `outv` from custom theme colors, matching upstream
     * `deriveCustomSurfaceTokens` in `linkpoint-design/docs/react/src/theme/customTheme.js`.
     */
    fun deriveCustomSurfaceTokens(
        colors: Map<String, String>,
        fallbackLight: Boolean? = null,
    ): Map<String, String> {
        val bgHex = colors["bg"]?.takeIf(::isValidHexColor)
            ?: colors["surf"]?.takeIf(::isValidHexColor)
        val surfHex = colors["surf"]?.takeIf(::isValidHexColor) ?: bgHex
        val surf2Hex = colors["surf2"]?.takeIf(::isValidHexColor) ?: surfHex

        if (bgHex == null || surfHex == null || surf2Hex == null) return emptyMap()

        val bg = parseHexToColor(bgHex) ?: return emptyMap()
        val surf = parseHexToColor(surfHex) ?: return emptyMap()
        val surf2 = parseHexToColor(surf2Hex) ?: return emptyMap()
        val pri = colors["pri"]?.let(::parseHexToColor)
        val ink = colors["ink"]?.let(::parseHexToColor)
        val ink2 = colors["ink2"]?.let(::parseHexToColor) ?: ink

        val isLight = inferLightPolarity(bg = bg, surf = surf, ink = ink, fallbackLight = fallbackLight)
        val surfLum = ColorContrast.relativeLuminance(surf)
        val surf2Lum = ColorContrast.relativeLuminance(surf2)
        val sameSurface = normalizeHexColor(surfHex) == normalizeHexColor(surf2Hex)

        val surfaceDim: Color
        val surfaceBright: Color
        val surfaceContainerLowest: Color
        val surfaceContainerLow: Color
        val surfaceContainer: Color
        val surfaceContainerHigh: Color
        val surfaceContainerHighest: Color

        if (isLight) {
            val lightAnchor = if (surfLum >= surf2Lum) surf else surf2
            val darkAnchor = if (surfLum >= surf2Lum) surf2 else surf
            surfaceBright = ColorContrast.blend(lightAnchor, Color.White, 0.35f)
            surfaceContainerLowest = ColorContrast.blend(lightAnchor, Color.White, 0.5f)
            if (sameSurface) {
                surfaceContainerLow = ColorContrast.blend(lightAnchor, Color.Black, 0.02f)
                surfaceContainer = ColorContrast.blend(lightAnchor, Color.Black, 0.04f)
                surfaceContainerHigh = ColorContrast.blend(lightAnchor, Color.Black, 0.07f)
                surfaceContainerHighest = ColorContrast.blend(darkAnchor, Color.Black, 0.10f)
                surfaceDim = ColorContrast.blend(darkAnchor, Color.Black, 0.12f)
            } else {
                surfaceContainerLow = ColorContrast.blend(lightAnchor, darkAnchor, 0.18f)
                surfaceContainer = ColorContrast.blend(lightAnchor, darkAnchor, 0.45f)
                surfaceContainerHigh = ColorContrast.blend(lightAnchor, darkAnchor, 0.78f)
                surfaceContainerHighest = ColorContrast.blend(darkAnchor, Color.Black, 0.04f)
                surfaceDim = ColorContrast.blend(darkAnchor, Color.Black, 0.08f)
            }
        } else {
            val lowAnchor = if (surfLum <= surf2Lum) surf else surf2
            val highAnchor = if (surfLum <= surf2Lum) surf2 else surf
            surfaceDim = ColorContrast.blend(bg, Color.Black, 0.15f)
            surfaceContainerLowest = ColorContrast.blend(bg, Color.Black, 0.20f)
            if (sameSurface) {
                surfaceContainerLow = ColorContrast.blend(lowAnchor, Color.White, 0.02f)
                surfaceContainer = ColorContrast.blend(lowAnchor, Color.White, 0.05f)
                surfaceContainerHigh = ColorContrast.blend(lowAnchor, Color.White, 0.09f)
                surfaceContainerHighest = ColorContrast.blend(highAnchor, Color.White, 0.12f)
                surfaceBright = ColorContrast.blend(highAnchor, Color.White, 0.16f)
            } else {
                surfaceContainerLow = ColorContrast.blend(lowAnchor, highAnchor, 0.12f)
                surfaceContainer = ColorContrast.blend(lowAnchor, highAnchor, 0.45f)
                surfaceContainerHigh = ColorContrast.blend(lowAnchor, highAnchor, 0.82f)
                surfaceContainerHighest = ColorContrast.blend(highAnchor, Color.White, 0.06f)
                surfaceBright = ColorContrast.blend(highAnchor, Color.White, 0.12f)
            }
        }

        val derived = LinkedHashMap<String, String>(10)
        derived["surfaceDim"] = colorToHex(surfaceDim)
        derived["surfaceBright"] = colorToHex(surfaceBright)
        derived["surfaceContainerLowest"] = colorToHex(surfaceContainerLowest)
        derived["surfaceContainerLow"] = colorToHex(surfaceContainerLow)
        derived["surfaceContainer"] = colorToHex(surfaceContainer)
        derived["surfaceContainerHigh"] = colorToHex(surfaceContainerHigh)
        derived["surfaceContainerHighest"] = colorToHex(surfaceContainerHighest)

        if (pri != null) {
            val priC = ColorContrast.blend(surf, pri, if (isLight) 0.16f else 0.22f)
            derived["priC"] = colorToHex(priC)
            val candidates = listOfNotNull(ink, ink2, Color.White, Color.Black)
            var bestInk = candidates.first()
            var bestScore = -1.0
            for (candidate in candidates) {
                val score = ColorContrast.contrastRatio(priC, candidate)
                if (score > bestScore) {
                    bestScore = score
                    bestInk = candidate
                }
            }
            derived["onpriC"] = colorToHex(bestInk)
        }

        if (ink2 != null) {
            derived["outv"] = colorToHex(ColorContrast.blend(surf, ink2, if (isLight) 0.35f else 0.32f))
        }

        return derived
    }

    /**
     * Infers whether the effective custom theme tokens represent a light palette, matching
     * [mergeWithPalette] polarity resolution before any OLED Void layout override is applied.
     */
    fun isLightPalette(
        colors: Map<String, String>?,
        fallbackColors: Map<String, String> = emptyMap(),
        fallbackLight: Boolean? = null,
    ): Boolean {
        val mergedBgHex = colors?.get("bg")?.takeIf(::isValidHexColor)
            ?: fallbackColors["bg"]?.takeIf(::isValidHexColor)
            ?: colors?.get("surf")?.takeIf(::isValidHexColor)
            ?: fallbackColors["surf"]?.takeIf(::isValidHexColor)
        val mergedSurfHex = colors?.get("surf")?.takeIf(::isValidHexColor)
            ?: fallbackColors["surf"]?.takeIf(::isValidHexColor)
            ?: mergedBgHex
        val mergedInkHex = colors?.get("ink")?.takeIf(::isValidHexColor)
            ?: fallbackColors["ink"]?.takeIf(::isValidHexColor)
        val bg = mergedBgHex?.let(::parseHexToColor)
        val surf = mergedSurfHex?.let(::parseHexToColor)
        if (bg == null || surf == null) {
            return fallbackLight ?: false
        }
        return inferLightPolarity(
            bg = bg,
            surf = surf,
            ink = mergedInkHex?.let(::parseHexToColor),
            fallbackLight = fallbackLight,
        )
    }

    /**
     * Audits raw and derived token values across all 34 WCAG AA contrast pairs
     * using [ColorContrast.contrastRatio]. Returns warnings for every pair below [minRatio].
     *
     * When [useVoidBackground] is true (e.g. LCARS or Metro layouts), resolves effective
     * OLED Void surfaces ([OledVoidTokens.BG], [OledVoidTokens.SURF], [OledVoidTokens.SURF2]),
     * derived void surface containers, and light-palette void ink overrides
     * ([OledVoidTokens.LIGHT_INK], [OledVoidTokens.LIGHT_INK2]) before auditing.
     */
    fun auditCustomThemeContrast(
        colors: Map<String, String>?,
        fallbackColors: Map<String, String> = emptyMap(),
        minRatio: Double = CONTRAST_AA_MIN,
        useVoidBackground: Boolean = false,
        fallbackLight: Boolean? = null,
    ): List<ThemeContrastWarning> {
        if (colors == null) return emptyList()
        val merged = LinkedHashMap<String, String>(fallbackColors.size + colors.size)
        merged.putAll(fallbackColors)
        merged.putAll(colors)

        val voidOverrides: Map<String, String> = if (useVoidBackground) {
            val lightPalette = isLightPalette(
                colors = colors,
                fallbackColors = fallbackColors,
                fallbackLight = fallbackLight,
            )
            LinkedHashMap<String, String>(8).apply {
                put("bg", OledVoidTokens.BG_HEX)
                put("surf", OledVoidTokens.SURF_HEX)
                put("surf2", OledVoidTokens.SURF2_HEX)
                put("surfaceContainerLow", OledVoidTokens.SURF_LOW_HEX)
                put("surfaceContainer", OledVoidTokens.SURF_HEX)
                put("surfaceContainerHigh", OledVoidTokens.SURF2_HEX)
                if (lightPalette) {
                    put("ink", OledVoidTokens.LIGHT_INK_HEX)
                    put("ink2", OledVoidTokens.LIGHT_INK2_HEX)
                }
            }
        } else {
            emptyMap()
        }

        val effectiveMerged = if (voidOverrides.isEmpty()) {
            merged
        } else {
            LinkedHashMap<String, String>(merged.size + voidOverrides.size).apply {
                putAll(merged)
                putAll(voidOverrides)
            }
        }
        val derived = deriveCustomSurfaceTokens(
            colors = effectiveMerged,
            fallbackLight = if (useVoidBackground) false else fallbackLight,
        )
        val warnings = mutableListOf<ThemeContrastWarning>()
        for (pair in CUSTOM_THEME_CONTRAST_PAIRS) {
            val fgHex = voidOverrides[pair.foregroundKey]
                ?: colors[pair.foregroundKey]
                ?: derived[pair.foregroundKey]
                ?: fallbackColors[pair.foregroundKey]
                ?: continue
            val bgHex = voidOverrides[pair.backgroundKey]
                ?: colors[pair.backgroundKey]
                ?: derived[pair.backgroundKey]
                ?: fallbackColors[pair.backgroundKey]
                ?: continue
            val fg = parseHexToColor(fgHex) ?: continue
            val bg = parseHexToColor(bgHex) ?: continue
            val ratio = ColorContrast.contrastRatio(fg, bg)
            if (ratio < minRatio) {
                warnings += ThemeContrastWarning(
                    labelRes = pair.labelRes,
                    foregroundKey = pair.foregroundKey,
                    backgroundKey = pair.backgroundKey,
                    ratio = ratio,
                )
            }
        }
        return warnings
    }

    /**
     * Audits the rendered colors produced by [buildLinkpointColorScheme] and
     * [buildLinkpointExtraColors] against [ColorContrast.textFloor] across all 34
     * [CUSTOM_THEME_CONTRAST_PAIRS], while separately checking raw contrast for pairs
     * touching user-edited tokens whose normalized hex differs from [fallbackColors].
     *
     * This eliminates false warnings on unmodified canonical palettes whose rendered
     * surfaces and foregrounds are clamped at runtime, while preserving immediate live
     * feedback when a user edits a token to a low-contrast color.
     */
    fun auditRenderedThemeContrast(
        draftColors: Map<String, String>?,
        basePalette: PaletteDef,
        fallbackColors: Map<String, String> = fallbackColorsForPalette(basePalette),
        layout: LayoutPack = LayoutPacks.DEFAULT,
        highContrast: Boolean = false,
        colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    ): ThemeContrastAuditResult {
        if (draftColors == null) return ThemeContrastAuditResult()
        val minRatio = ColorContrast.textFloor(highContrast)

        val editedKeys = LinkedHashSet<String>()
        for ((key, rawHex) in draftColors) {
            if (!isValidHexColor(rawHex)) continue
            val normalizedDraft = normalizeHexColor(rawHex)
            val fallbackHex = fallbackColors[key]?.takeIf(::isValidHexColor)?.let(::normalizeHexColor)
            if (fallbackHex == null || normalizedDraft != fallbackHex) {
                editedKeys += key
            }
        }

        val effectivePalette = if (editedKeys.isEmpty()) {
            basePalette
        } else {
            mergeWithPalette(
                base = basePalette,
                customTheme = CustomTheme(
                    version = SCHEMA_VERSION,
                    active = true,
                    name = basePalette.name,
                    colors = draftColors,
                ),
            )
        }

        val scheme = buildLinkpointColorScheme(
            palette = effectivePalette,
            layout = layout,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
        val extra = buildLinkpointExtraColors(
            palette = effectivePalette,
            layout = layout,
            scheme = scheme,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
        val renderedTokens = mapOf(
            "ink" to scheme.onSurface,
            "onpriC" to scheme.onPrimaryContainer,
            "ink2" to scheme.onSurfaceVariant,
            "muted" to extra.mutedOnSurface,
            "pri" to scheme.primary,
            "sec" to scheme.secondary,
            "sec2" to scheme.tertiary,
            "ok" to extra.ok,
            "warn" to extra.warn,
            "err" to scheme.error,
            "onok" to extra.onOk,
            "onwarn" to extra.onWarn,
            "onerr" to scheme.onError,
            "bg" to scheme.background,
            "surf" to scheme.surface,
            "surf2" to scheme.surfaceContainerHigh,
            "surfaceContainerLow" to scheme.surfaceContainerLow,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "priC" to scheme.primaryContainer,
        )

        val renderedWarnings = mutableListOf<ThemeContrastWarning>()
        val renderedPairKeys = HashSet<Pair<String, String>>()
        for (pair in CUSTOM_THEME_CONTRAST_PAIRS) {
            val fg = renderedTokens[pair.foregroundKey] ?: continue
            val bg = renderedTokens[pair.backgroundKey] ?: continue
            val ratio = ColorContrast.contrastRatio(fg, bg)
            if (ratio < minRatio) {
                renderedWarnings += ThemeContrastWarning(
                    labelRes = pair.labelRes,
                    foregroundKey = pair.foregroundKey,
                    backgroundKey = pair.backgroundKey,
                    ratio = ratio,
                )
                renderedPairKeys += (pair.foregroundKey to pair.backgroundKey)
            }
        }

        if (editedKeys.isEmpty()) {
            return ThemeContrastAuditResult(
                renderedWarnings = renderedWarnings,
                adjustedUserEditWarnings = emptyList(),
            )
        }

        val touchedKeys = LinkedHashSet<String>(editedKeys)
        if ("bg" in editedKeys || "surf" in editedKeys || "surf2" in editedKeys) {
            touchedKeys += "surfaceContainerLow"
            touchedKeys += "surfaceContainer"
            touchedKeys += "surfaceContainerHigh"
        }
        if ("pri" in editedKeys || "surf" in editedKeys) {
            touchedKeys += "priC"
            touchedKeys += "onpriC"
        }

        val rawWarnings = auditCustomThemeContrast(
            colors = draftColors,
            fallbackColors = fallbackColors,
            minRatio = minRatio,
            useVoidBackground = layout.useVoidBackground,
            fallbackLight = basePalette.light,
        )
        val adjustedUserEditWarnings = rawWarnings.filter { warning ->
            (warning.foregroundKey in touchedKeys || warning.backgroundKey in touchedKeys) &&
                (warning.foregroundKey to warning.backgroundKey) !in renderedPairKeys
        }

        return ThemeContrastAuditResult(
            renderedWarnings = renderedWarnings,
            adjustedUserEditWarnings = adjustedUserEditWarnings,
        )
    }

    /**
     * Merges active [customTheme] token overrides onto [base], selectively preserving
     * untouched tonal surface containers (`surfaceDim`..`surfaceBright`) plus `priC`,
     * `onpriC`, and `outv` unless their driving tokens or polarity change (or base values
     * are missing), while honoring explicit overrides and recomputing contrast-safe
     * `onpri` and `onsec` whenever `pri` or `sec` overrides change.
     */
    fun mergeWithPalette(
        base: PaletteDef,
        customTheme: CustomTheme?,
    ): PaletteDef {
        if (customTheme == null || !customTheme.active || customTheme.colors.isEmpty()) {
            return base
        }

        val mergedColors = LinkedHashMap<String, Long>(base.c.size + customTheme.colors.size)
        mergedColors.putAll(base.c)
        for ((key, hex) in customTheme.colors) {
            val argb = parseHexToArgbLong(hex) ?: continue
            mergedColors[key] = argb
        }

        val mergedBg = mergedColors["bg"]?.let(::Color) ?: Color(base.c.getValue("bg"))
        val mergedSurf = mergedColors["surf"]?.let(::Color) ?: mergedBg
        val mergedInk = mergedColors["ink"]?.let(::Color)
        val effectiveLight = inferLightPolarity(
            bg = mergedBg,
            surf = mergedSurf,
            ink = mergedInk,
            fallbackLight = base.light,
        )

        fun tokenChanged(key: String): Boolean = mergedColors[key] != base.c[key]

        val bgChanged = tokenChanged("bg")
        val surfChanged = tokenChanged("surf")
        val surf2Changed = tokenChanged("surf2")
        val priChanged = tokenChanged("pri")
        val inkChanged = tokenChanged("ink")
        val ink2Changed = tokenChanged("ink2")
        val polarityChanged = effectiveLight != base.light

        val tonalSurfacesChanged = polarityChanged || bgChanged || surfChanged || surf2Changed
        val priCChanged = polarityChanged || surfChanged || priChanged
        val onPriCChanged = polarityChanged || surfChanged || priChanged || inkChanged || ink2Changed
        val outvChanged = polarityChanged || surfChanged || inkChanged || ink2Changed

        val explicitPriC = customTheme.colors["priC"]?.let(::parseHexToArgbLong)
        val explicitOnPriC = customTheme.colors["onpriC"]?.let(::parseHexToArgbLong)
        val explicitOutv = customTheme.colors["outv"]?.let(::parseHexToArgbLong)

        val needsDerivedTonalSurfaces = tonalSurfacesChanged ||
            base.surfaceDim == null ||
            base.surfaceContainerLowest == null ||
            base.surfaceContainerLow == null ||
            base.surfaceContainer == null ||
            base.surfaceContainerHigh == null ||
            base.surfaceContainerHighest == null ||
            base.surfaceBright == null
        val needsDerivedPriC = explicitPriC == null && (priCChanged || base.c["priC"] == null)
        val needsDerivedOnPriC = explicitOnPriC == null && (onPriCChanged || base.c["onpriC"] == null)
        val needsDerivedOutv = explicitOutv == null && (outvChanged || base.c["outv"] == null)

        val derived = if (needsDerivedTonalSurfaces || needsDerivedPriC || needsDerivedOnPriC || needsDerivedOutv) {
            val mergedHexColors = LinkedHashMap<String, String>(mergedColors.size)
            for ((key, argb) in mergedColors) {
                mergedHexColors[key] = argbLongToHex(argb)
            }
            deriveCustomSurfaceTokens(mergedHexColors, fallbackLight = base.light)
        } else {
            emptyMap()
        }

        if (needsDerivedPriC) {
            derived["priC"]?.let(::parseHexToArgbLong)?.let { mergedColors["priC"] = it }
        }
        if (needsDerivedOnPriC) {
            derived["onpriC"]?.let(::parseHexToArgbLong)?.let { mergedColors["onpriC"] = it }
        }
        if (needsDerivedOutv) {
            derived["outv"]?.let(::parseHexToArgbLong)?.let { mergedColors["outv"] = it }
        }

        val explicitOnPri = customTheme.colors["onpri"]?.let(::parseHexToArgbLong)
        if (explicitOnPri == null && priChanged) {
            mergedColors["pri"]?.let(::Color)?.let { mergedPri ->
                val preferred = base.c["onpri"]?.let(::Color) ?: if (effectiveLight) Color.White else mergedBg
                val alternate = mergedInk ?: if (effectiveLight) Color.Black else Color.White
                mergedColors["onpri"] = colorToArgbLong(
                    ColorContrast.bestOnColor(
                        container = mergedPri,
                        preferred = preferred,
                        alternate = alternate,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    ),
                )
            }
        }
        val explicitOnSec = customTheme.colors["onsec"]?.let(::parseHexToArgbLong)
        if (explicitOnSec == null && mergedColors["sec"] != base.c["sec"]) {
            mergedColors["sec"]?.let(::Color)?.let { mergedSec ->
                val preferred = base.c["onsec"]?.let(::Color) ?: if (effectiveLight) Color.White else mergedBg
                val alternate = mergedInk ?: if (effectiveLight) Color.Black else Color.White
                mergedColors["onsec"] = colorToArgbLong(
                    ColorContrast.bestOnColor(
                        container = mergedSec,
                        preferred = preferred,
                        alternate = alternate,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    ),
                )
            }
        }

        val mergedColorScheme = mergeColorSchemeOverrides(
            base = base,
            mergedColors = mergedColors,
            effectiveLight = effectiveLight,
        )

        fun resolveTonalSurface(baseValue: Long?, key: String): Long? = if (!tonalSurfacesChanged && baseValue != null) {
            baseValue
        } else {
            derived[key]?.let(::parseHexToArgbLong) ?: baseValue
        }

        return PaletteDef(
            key = base.key,
            name = normalizeThemeName(customTheme.name),
            light = effectiveLight,
            note = base.note,
            c = mergedColors,
            surfaceDim = resolveTonalSurface(base.surfaceDim, "surfaceDim"),
            surfaceContainerLowest = resolveTonalSurface(base.surfaceContainerLowest, "surfaceContainerLowest"),
            surfaceContainerLow = resolveTonalSurface(base.surfaceContainerLow, "surfaceContainerLow"),
            surfaceContainer = resolveTonalSurface(base.surfaceContainer, "surfaceContainer"),
            surfaceContainerHigh = resolveTonalSurface(base.surfaceContainerHigh, "surfaceContainerHigh"),
            surfaceContainerHighest = resolveTonalSurface(base.surfaceContainerHighest, "surfaceContainerHighest"),
            surfaceBright = resolveTonalSurface(base.surfaceBright, "surfaceBright"),
            effects = base.effects,
            desktopAdaptation = base.desktopAdaptation,
            colorScheme = mergedColorScheme,
        )
    }

    private fun mergeColorSchemeOverrides(
        base: PaletteDef,
        mergedColors: Map<String, Long>,
        effectiveLight: Boolean,
    ): PaletteColorSchemeOverrides? {
        val baseOverrides = base.colorScheme ?: return null
        if (effectiveLight != base.light) return null

        fun tokenChanged(key: String): Boolean = mergedColors[key] != base.c[key]

        val priChanged = tokenChanged("pri")
        val secChanged = tokenChanged("sec")
        val sec2Changed = tokenChanged("sec2")
        val errChanged = tokenChanged("err")
        val bgChanged = tokenChanged("bg")
        val surfChanged = tokenChanged("surf")
        val surf2Changed = tokenChanged("surf2")
        val inkChanged = tokenChanged("ink")
        val ink2Changed = tokenChanged("ink2")

        val surfaceVariantInvalidated = bgChanged || surfChanged || surf2Changed
        val outlineInvalidated = inkChanged || ink2Changed
        val inverseSurfaceInvalidated = bgChanged || surfChanged || inkChanged

        val merged = PaletteColorSchemeOverrides(
            secondaryContainer = baseOverrides.secondaryContainer.takeUnless { secChanged },
            onSecondaryContainer = baseOverrides.onSecondaryContainer.takeUnless { secChanged },
            onTertiary = baseOverrides.onTertiary.takeUnless { sec2Changed },
            tertiaryContainer = baseOverrides.tertiaryContainer.takeUnless { sec2Changed },
            onTertiaryContainer = baseOverrides.onTertiaryContainer.takeUnless { sec2Changed },
            errorContainer = baseOverrides.errorContainer.takeUnless { errChanged },
            onErrorContainer = baseOverrides.onErrorContainer.takeUnless { errChanged },
            surfaceVariant = baseOverrides.surfaceVariant.takeUnless { surfaceVariantInvalidated },
            outline = baseOverrides.outline.takeUnless { outlineInvalidated },
            inverseSurface = baseOverrides.inverseSurface.takeUnless { inverseSurfaceInvalidated },
            inverseOnSurface = baseOverrides.inverseOnSurface.takeUnless { inverseSurfaceInvalidated },
            inversePrimary = baseOverrides.inversePrimary.takeUnless { priChanged },
        )
        return merged.takeUnless { it == EMPTY_COLOR_SCHEME_OVERRIDES }
    }

    private val EMPTY_COLOR_SCHEME_OVERRIDES = PaletteColorSchemeOverrides()
}
