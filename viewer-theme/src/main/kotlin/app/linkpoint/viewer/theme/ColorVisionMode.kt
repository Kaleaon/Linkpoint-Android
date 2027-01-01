package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/**
 * User-selectable color-vision deficiency (CVD) palette remapping mode.
 *
 * When active (`!= OFF`), Linkpoint remaps semantic status tokens (`ok`, `warn`, `error`, `info`,
 * and their container variants), 3D gizmos, and minimap/radar overlays onto Okabe-Ito-inspired
 * colorblind-safe anchors before running [ColorContrast] WCAG luminance clamping.
 */
@Immutable
enum class ColorVisionMode(val storageKey: String) {
    OFF("off"),
    PROTANOPIA("protanopia"),
    DEUTERANOPIA("deuteranopia"),
    TRITANOPIA("tritanopia"),
    ;

    val isActive: Boolean
        get() = this != OFF

    companion object {
        fun fromStorageKey(key: String?): ColorVisionMode = entries.firstOrNull {
            it.storageKey.equals(key?.trim(), ignoreCase = true)
        } ?: OFF
    }
}

/**
 * Okabe-Ito-inspired semantic color anchors and linear-sRGB CVD simulation helpers.
 *
 * - **Protanopia & Deuteranopia** (red-green CVD; surviving blue-yellow + lightness plane):
 *   - `ok` -> Cerulean / Sky Blue (`#0052CC` light, `#5CC2FF` dark)
 *   - `warn` -> Golden Ochre / Vivid Yellow (`#7A5C00` light, `#F5E642` dark)
 *   - `error` -> Crimson-Magenta / Vermilion (`#A61248` light, `#FF5E3A` dark)
 *   - `info` -> Deep Violet / Periwinkle Violet (`#5C1F7A` light, `#866FFB` dark)
 * - **Tritanopia** (blue-yellow CVD; surviving cyan-red + lightness plane):
 *   - `ok` -> Deep Teal / Mint-Cyan (`#007366` light, `#26E6CC` dark)
 *   - `warn` -> Dark Warm Amber / Bright Cream-Yellow (`#664C00` light, `#FFE966` dark)
 *   - `error` -> Deep Crimson / Vivid Coral-Crimson (`#BD1428` light, `#FF4D5E` dark)
 *   - `info` -> Deep Indigo / Lavender Indigo (`#24195C` light, `#968FD9` dark)
 */
object ColorVisionPalette {
    // Protanopia & Deuteranopia (orthogonal blue / yellow-ochre / crimson-vermilion / deep-violet)
    private val RG_OK_LIGHT = Color(0xFF0052CC)
    private val RG_OK_DARK = Color(0xFF5CC2FF)
    private val RG_ERROR_LIGHT = Color(0xFFA61248)
    private val RG_ERROR_DARK = Color(0xFFFF5E3A)
    private val RG_WARN_LIGHT = Color(0xFF7A5C00)
    private val RG_WARN_DARK = Color(0xFFF5E642)
    private val RG_INFO_LIGHT = Color(0xFF5C1F7A)
    private val RG_INFO_DARK = Color(0xFF866FFB)

    // Tritanopia (orthogonal teal-cyan / dark-amber & cream-yellow / crimson / deep-indigo)
    private val TRITAN_OK_LIGHT = Color(0xFF007366)
    private val TRITAN_OK_DARK = Color(0xFF26E6CC)
    private val TRITAN_ERROR_LIGHT = Color(0xFFBD1428)
    private val TRITAN_ERROR_DARK = Color(0xFFFF4D5E)
    private val TRITAN_WARN_LIGHT = Color(0xFF664C00)
    private val TRITAN_WARN_DARK = Color(0xFFFFE966)
    private val TRITAN_INFO_LIGHT = Color(0xFF24195C)
    private val TRITAN_INFO_DARK = Color(0xFF968FD9)

    fun okAnchor(mode: ColorVisionMode, isLight: Boolean): Color? = when (mode) {
        ColorVisionMode.OFF -> null
        ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA -> if (isLight) RG_OK_LIGHT else RG_OK_DARK
        ColorVisionMode.TRITANOPIA -> if (isLight) TRITAN_OK_LIGHT else TRITAN_OK_DARK
    }

    fun errorAnchor(mode: ColorVisionMode, isLight: Boolean): Color? = when (mode) {
        ColorVisionMode.OFF -> null
        ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA -> if (isLight) RG_ERROR_LIGHT else RG_ERROR_DARK
        ColorVisionMode.TRITANOPIA -> if (isLight) TRITAN_ERROR_LIGHT else TRITAN_ERROR_DARK
    }

    fun warnAnchor(mode: ColorVisionMode, isLight: Boolean): Color? = when (mode) {
        ColorVisionMode.OFF -> null
        ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA -> if (isLight) RG_WARN_LIGHT else RG_WARN_DARK
        ColorVisionMode.TRITANOPIA -> if (isLight) TRITAN_WARN_LIGHT else TRITAN_WARN_DARK
    }

    fun infoAnchor(mode: ColorVisionMode, isLight: Boolean): Color? = when (mode) {
        ColorVisionMode.OFF -> null
        ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA -> if (isLight) RG_INFO_LIGHT else RG_INFO_DARK
        ColorVisionMode.TRITANOPIA -> if (isLight) TRITAN_INFO_LIGHT else TRITAN_INFO_DARK
    }

    /**
     * Remaps an arbitrary user-picked custom color (such as a Contact Set or radar contact tint)
     * into a CVD-safe Okabe-Ito hue band when [mode] is active, preserving achromatic colors and
     * passing through unchanged when [mode] is [ColorVisionMode.OFF].
     */
    fun remapCustomColor(
        color: Color,
        mode: ColorVisionMode,
        isLight: Boolean,
    ): Color {
        if (mode == ColorVisionMode.OFF) return color
        val hsl = ColorContrast.toHsl(color)
        if (hsl.s < 0.12) return color
        val h = hsl.h
        return when (mode) {
            ColorVisionMode.OFF -> color

            ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA -> when {
                h < 35 || h >= 330 -> if (isLight) RG_ERROR_LIGHT else RG_ERROR_DARK
                h in 35..80 -> if (isLight) RG_WARN_LIGHT else RG_WARN_DARK
                h in 81..175 -> if (isLight) RG_OK_LIGHT else RG_OK_DARK
                h in 176..255 -> if (isLight) RG_OK_LIGHT else RG_OK_DARK
                else -> if (isLight) RG_INFO_LIGHT else RG_INFO_DARK
            }

            ColorVisionMode.TRITANOPIA -> when {
                h < 35 || h >= 330 -> if (isLight) TRITAN_ERROR_LIGHT else TRITAN_ERROR_DARK
                h in 35..100 -> if (isLight) TRITAN_WARN_LIGHT else TRITAN_WARN_DARK
                h in 101..205 -> if (isLight) TRITAN_OK_LIGHT else TRITAN_OK_DARK
                h in 206..270 -> if (isLight) TRITAN_INFO_LIGHT else TRITAN_INFO_DARK
                else -> if (isLight) TRITAN_WARN_LIGHT else TRITAN_WARN_DARK
            }
        }
    }

    /**
     * Simulates how [color] appears under [mode] using Viénot (1999) / Machado (2009)
     * linear-sRGB dichromacy projection matrices.
     */
    fun simulateCvd(color: Color, mode: ColorVisionMode): Color {
        if (mode == ColorVisionMode.OFF) return color
        val r = srgbToLinear(color.red.toDouble())
        val g = srgbToLinear(color.green.toDouble())
        val b = srgbToLinear(color.blue.toDouble())
        val (sr, sg, sb) = when (mode) {
            ColorVisionMode.OFF -> Triple(r, g, b)

            ColorVisionMode.PROTANOPIA -> Triple(
                0.152286 * r + 1.052583 * g - 0.204868 * b,
                0.114503 * r + 0.786281 * g + 0.099216 * b,
                -0.003882 * r - 0.048116 * g + 1.051998 * b,
            )

            ColorVisionMode.DEUTERANOPIA -> Triple(
                0.367322 * r + 0.860646 * g - 0.227968 * b,
                0.280085 * r + 0.672501 * g + 0.047413 * b,
                -0.011820 * r + 0.042940 * g + 0.968881 * b,
            )

            ColorVisionMode.TRITANOPIA -> Triple(
                1.255528 * r - 0.076749 * g - 0.178779 * b,
                -0.078411 * r + 0.930809 * g + 0.147602 * b,
                0.004733 * r + 0.691367 * g + 0.303900 * b,
            )
        }
        return Color(
            red = linearToSrgb(sr.coerceIn(0.0, 1.0)).toFloat(),
            green = linearToSrgb(sg.coerceIn(0.0, 1.0)).toFloat(),
            blue = linearToSrgb(sb.coerceIn(0.0, 1.0)).toFloat(),
            alpha = color.alpha,
        )
    }

    private fun srgbToLinear(c: Double): Double = if (c <= 0.04045) {
        c / 12.92
    } else {
        ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun linearToSrgb(c: Double): Double = if (c <= 0.0031308) {
        12.92 * c
    } else {
        1.055 * c.pow(1.0 / 2.4) - 0.055
    }
}
