package app.linkpoint.wear.ui

import androidx.annotation.ColorInt
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearColorVisionMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Immutable, contrast-verified Always-On Display ambient tokens for `:wear` surfaces.
 */
@Immutable
data class WearResolvedAmbientAod(
    val lowBitColorBudget: Int,
    val maxOnPixelRatio: Double,
    val maxLuminance: Double,
    @param:ColorInt val textArgb: Int,
    @param:ColorInt val accentArgb: Int,
    val minTextContrastRatio: Double,
) {
    val text: Color get() = Color(textArgb)
    val accent: Color get() = Color(accentArgb)
}

/**
 * Immutable, OLED-safe, WCAG 2.1 AA contrast-verified semantic palette for `:wear` Compose screens
 * and Wear ProtoLayout Tiles.
 */
@Immutable
data class WearResolvedPalette(
    val paletteKey: String,
    @param:ColorInt val tileBackgroundArgb: Int,
    @param:ColorInt val cardSurfaceArgb: Int,
    @param:ColorInt val chipSurfaceArgb: Int,
    @param:ColorInt val chipDisabledArgb: Int,
    @param:ColorInt val outlineArgb: Int,
    @param:ColorInt val primaryArgb: Int,
    @param:ColorInt val onPrimaryArgb: Int,
    @param:ColorInt val primaryContainerArgb: Int,
    @param:ColorInt val onPrimaryContainerArgb: Int,
    @param:ColorInt val secondaryArgb: Int,
    @param:ColorInt val onSecondaryArgb: Int,
    @param:ColorInt val onlineArgb: Int,
    @param:ColorInt val awayArgb: Int,
    @param:ColorInt val onAwayArgb: Int,
    @param:ColorInt val busyArgb: Int,
    @param:ColorInt val onBusyArgb: Int,
    @param:ColorInt val offlineArgb: Int,
    @param:ColorInt val errorArgb: Int,
    @param:ColorInt val textPrimaryArgb: Int,
    @param:ColorInt val textSecondaryArgb: Int,
    @param:ColorInt val voiceLiveArgb: Int,
    @param:ColorInt val onVoiceLiveArgb: Int,
    @param:ColorInt val positiveArgb: Int,
    @param:ColorInt val onPositiveArgb: Int,
    @param:ColorInt val confirmArgb: Int,
    @param:ColorInt val onConfirmArgb: Int,
    @param:ColorInt val activeArgb: Int,
    @param:ColorInt val onActiveArgb: Int,
    @param:ColorInt val voiceMutedArgb: Int,
    @param:ColorInt val onVoiceMutedArgb: Int,
    @param:ColorInt val dangerArgb: Int,
    @param:ColorInt val onDangerArgb: Int,
    val surfaceElevationBounds: WearSurfaceElevationBounds,
    val ambientAod: WearResolvedAmbientAod,
    val highContrast: Boolean = false,
    val colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
) {
    val tileBackground: Color get() = Color(tileBackgroundArgb)
    val cardSurface: Color get() = Color(cardSurfaceArgb)
    val chipSurface: Color get() = Color(chipSurfaceArgb)
    val chipDisabled: Color get() = Color(chipDisabledArgb)
    val outline: Color get() = Color(outlineArgb)
    val primary: Color get() = Color(primaryArgb)
    val onPrimary: Color get() = Color(onPrimaryArgb)
    val primaryContainer: Color get() = Color(primaryContainerArgb)
    val onPrimaryContainer: Color get() = Color(onPrimaryContainerArgb)
    val secondary: Color get() = Color(secondaryArgb)
    val onSecondary: Color get() = Color(onSecondaryArgb)
    val online: Color get() = Color(onlineArgb)
    val away: Color get() = Color(awayArgb)
    val onAway: Color get() = Color(onAwayArgb)
    val busy: Color get() = Color(busyArgb)
    val onBusy: Color get() = Color(onBusyArgb)
    val offline: Color get() = Color(offlineArgb)
    val error: Color get() = Color(errorArgb)
    val textPrimary: Color get() = Color(textPrimaryArgb)
    val textSecondary: Color get() = Color(textSecondaryArgb)
    val voiceLive: Color get() = Color(voiceLiveArgb)
    val onVoiceLive: Color get() = Color(onVoiceLiveArgb)
    val positive: Color get() = Color(positiveArgb)
    val onPositive: Color get() = Color(onPositiveArgb)
    val confirm: Color get() = Color(confirmArgb)
    val onConfirm: Color get() = Color(onConfirmArgb)
    val active: Color get() = Color(activeArgb)
    val onActive: Color get() = Color(onActiveArgb)
    val voiceMuted: Color get() = Color(voiceMutedArgb)
    val onVoiceMuted: Color get() = Color(onVoiceMutedArgb)
    val danger: Color get() = Color(dangerArgb)
    val onDanger: Color get() = Color(onDangerArgb)

    @ColorInt
    fun statusArgb(connected: Boolean, presenceStatus: PresenceStatus): Int = when {
        !connected -> offlineArgb
        presenceStatus == PresenceStatus.AWAY -> awayArgb
        presenceStatus == PresenceStatus.BUSY -> busyArgb
        else -> onlineArgb
    }

    fun statusColor(connected: Boolean, presenceStatus: PresenceStatus): Color = Color(statusArgb(connected, presenceStatus))
}

/**
 * Shared accessible color palette resolver for the `:wear` companion UI and Wear Tile.
 *
 * Resolves any phone palette key via [GeneratedWearDesignTokens] into an OLED-safe dark
 * [WearResolvedPalette] where:
 * - [PresenceStatus.AWAY] and [PresenceStatus.BUSY] always receive distinct semantic colors.
 * - Every status, accent, and text foreground meets WCAG 2.2 AA (`>= 4.5:1`) against the card
 *   surface, chip surface, and pure OLED black tile background.
 * - Outline chrome meets WCAG 2.2 AA non-text contrast (`>= 3.0:1`) against the card surface,
 *   chip surface, and pure OLED black tile background.
 * - Every interactive button container/content pair meets WCAG 2.2 AA (`>= 4.5:1`).
 */
object WearStatusPalette {
    private const val MIN_AA_CONTRAST = 4.6
    private const val MIN_HC_TEXT_CONTRAST = 7.1
    private const val MIN_UI_CONTRAST = 3.1
    private const val MIN_HC_UI_CONTRAST = 4.6
    private const val MAX_CARD_LUMINANCE = 0.035
    private const val OLED_CARD_LUMINANCE_CEILING = 0.05
    private const val MAX_CHIP_LUMINANCE = 0.065
    private const val MAX_MUTED_LUMINANCE = 0.12
    private const val MAX_HC_MUTED_LUMINANCE = 0.085
    private const val CHANNEL_MASK = 0xFF
    private const val ALPHA_OPAQUE = 0xFF shl 24

    // Okabe-Ito-inspired dark-surface CVD anchors matching viewer-theme ColorVisionPalette.
    private val RG_OK_DARK_ARGB: Int = packRgb(0x5C, 0xC2, 0xFF)
    private val RG_WARN_DARK_ARGB: Int = packRgb(0xF5, 0xE6, 0x42)
    private val RG_ERROR_DARK_ARGB: Int = packRgb(0xFF, 0x5E, 0x3A)
    private val RG_INFO_DARK_ARGB: Int = packRgb(0x86, 0x6F, 0xFB)
    private val TRITAN_OK_DARK_ARGB: Int = packRgb(0x26, 0xE6, 0xCC)
    private val TRITAN_WARN_DARK_ARGB: Int = packRgb(0xFF, 0xE9, 0x66)
    private val TRITAN_ERROR_DARK_ARGB: Int = packRgb(0xFF, 0x4D, 0x5E)
    private val TRITAN_INFO_DARK_ARGB: Int = packRgb(0x96, 0x8F, 0xD9)

    val DEFAULT: WearResolvedPalette = resolve(GeneratedWearDesignTokens.DEFAULT_PALETTE_KEY)

    @ColorInt val ONLINE_ARGB: Int = DEFAULT.onlineArgb

    @ColorInt val AWAY_ARGB: Int = DEFAULT.awayArgb

    @ColorInt val BUSY_ARGB: Int = DEFAULT.busyArgb

    @ColorInt val OFFLINE_ARGB: Int = DEFAULT.offlineArgb

    @ColorInt val ERROR_ARGB: Int = DEFAULT.errorArgb

    @ColorInt val CARD_SURFACE_ARGB: Int = DEFAULT.cardSurfaceArgb

    @ColorInt val TILE_BACKGROUND_ARGB: Int = DEFAULT.tileBackgroundArgb

    @ColorInt val TEXT_PRIMARY_ARGB: Int = DEFAULT.textPrimaryArgb

    @ColorInt val TEXT_SECONDARY_ARGB: Int = DEFAULT.textSecondaryArgb

    @ColorInt val TEXT_ON_AMBER_ARGB: Int = DEFAULT.onAwayArgb

    @ColorInt val VOICE_LIVE_ARGB: Int = DEFAULT.voiceLiveArgb

    @ColorInt val ON_VOICE_LIVE_ARGB: Int = DEFAULT.onVoiceLiveArgb

    @ColorInt val POSITIVE_ARGB: Int = DEFAULT.positiveArgb

    @ColorInt val ON_POSITIVE_ARGB: Int = DEFAULT.onPositiveArgb

    @ColorInt val CONFIRM_ARGB: Int = DEFAULT.confirmArgb

    @ColorInt val ON_CONFIRM_ARGB: Int = DEFAULT.onConfirmArgb

    @ColorInt val ACTIVE_ARGB: Int = DEFAULT.activeArgb

    @ColorInt val ON_ACTIVE_ARGB: Int = DEFAULT.onActiveArgb

    @ColorInt val VOICE_MUTED_ARGB: Int = DEFAULT.voiceMutedArgb

    @ColorInt val ON_VOICE_MUTED_ARGB: Int = DEFAULT.onVoiceMutedArgb

    @ColorInt val CHIP_SURFACE_ARGB: Int = DEFAULT.chipSurfaceArgb

    @ColorInt val CHIP_DISABLED_ARGB: Int = DEFAULT.chipDisabledArgb

    @ColorInt val DANGER_ARGB: Int = DEFAULT.dangerArgb

    @ColorInt val ON_DANGER_ARGB: Int = DEFAULT.onDangerArgb

    val Online: Color = DEFAULT.online
    val Away: Color = DEFAULT.away
    val Busy: Color = DEFAULT.busy
    val Offline: Color = DEFAULT.offline
    val Error: Color = DEFAULT.error
    val CardSurface: Color = DEFAULT.cardSurface
    val TextPrimary: Color = DEFAULT.textPrimary
    val TextSecondary: Color = DEFAULT.textSecondary
    val TextOnAmber: Color = DEFAULT.onAway
    val VoiceLive: Color = DEFAULT.voiceLive
    val Positive: Color = DEFAULT.positive
    val Confirm: Color = DEFAULT.confirm
    val Active: Color = DEFAULT.active
    val VoiceMuted: Color = DEFAULT.voiceMuted
    val Danger: Color = DEFAULT.danger

    fun resolve(
        paletteKey: String,
        highContrast: Boolean = false,
        colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
    ): WearResolvedPalette {
        val canonical = GeneratedWearDesignTokens.resolve(paletteKey)
        val minTextContrast = if (highContrast) MIN_HC_TEXT_CONTRAST else MIN_AA_CONTRAST
        val minUiContrast = if (highContrast) MIN_HC_UI_CONTRAST else MIN_UI_CONTRAST
        val maxMutedLuminance = if (highContrast) MAX_HC_MUTED_LUMINANCE else MAX_MUTED_LUMINANCE

        val rawOk = cvdOkAnchor(colorVisionMode) ?: canonical.okArgb
        val rawWarn = cvdWarnAnchor(colorVisionMode) ?: canonical.warnArgb
        val rawError = cvdErrorAnchor(colorVisionMode) ?: canonical.errorArgb
        val rawInfo = cvdInfoAnchor(colorVisionMode) ?: canonical.infoArgb

        val tileBg = GeneratedWearDesignTokens.OLED_BACKGROUND_ARGB
        val bounds = canonical.surfaceElevationBounds
        val effectiveCardMaxLuminance = if (bounds.maxLuminance > 0.0) {
            min(bounds.maxLuminance, OLED_CARD_LUMINANCE_CEILING).coerceAtLeast(bounds.minLuminance)
        } else {
            MAX_CARD_LUMINANCE
        }
        val effectiveChipMaxLuminance = min(bounds.maxLuminance, MAX_CHIP_LUMINANCE)
            .coerceAtLeast(effectiveCardMaxLuminance)
        val cardSurface = ensureDarkSurfaceArgb(canonical.surfaceArgb, effectiveCardMaxLuminance)
        val chipSurface = ensureDarkSurfaceArgb(canonical.surfaceVariantArgb, effectiveChipMaxLuminance)
        val chipDisabled = ensureDarkSurfaceArgb(canonical.surfaceArgb, effectiveCardMaxLuminance)
        val brightestDarkSurface = if (relativeLuminance(chipSurface) >= relativeLuminance(cardSurface)) {
            chipSurface
        } else {
            cardSurface
        }

        val outline = ensureMinContrastOnDarkArgb(
            foregroundArgb = canonical.outlineArgb,
            backgroundArgb = brightestDarkSurface,
            minContrast = minUiContrast,
        )

        val textPrimary = ensureMinContrastOnDarkArgb(canonical.inkArgb, brightestDarkSurface, minTextContrast)
        val textSecondary = ensureMinContrastOnDarkArgb(canonical.inkSecondaryArgb, brightestDarkSurface, minTextContrast)

        val primary = ensureMinContrastOnDarkArgb(canonical.primaryArgb, brightestDarkSurface, minTextContrast)
        val onPrimary = pickAccessibleOnColorArgb(primary, canonical.onPrimaryArgb, minTextContrast)
        val primaryContainer = ensureDarkSurfaceArgb(canonical.primaryContainerArgb, maxMutedLuminance)
        val onPrimaryContainer = pickAccessibleOnColorArgb(primaryContainer, canonical.onPrimaryContainerArgb, minTextContrast)

        val secondary = ensureMinContrastOnDarkArgb(canonical.secondaryArgb, brightestDarkSurface, minTextContrast)
        val onSecondary = pickAccessibleOnColorArgb(secondary, canonical.onSecondaryArgb, minTextContrast)

        val online = ensureMinContrastOnDarkArgb(rawOk, brightestDarkSurface, minTextContrast)
        val away = ensureMinContrastOnDarkArgb(rawWarn, brightestDarkSurface, minTextContrast)
        val onAway = pickAccessibleOnColorArgb(away, canonical.onWarnArgb, minTextContrast)

        val busyCandidate = pickDistinctBusyCandidate(
            errorArgb = rawError,
            infoArgb = rawInfo,
            secondaryArgb = canonical.secondaryArgb,
            awayArgb = away,
            surfaceArgb = brightestDarkSurface,
            minContrast = minTextContrast,
        )
        val busy = ensureMinContrastOnDarkArgb(busyCandidate, brightestDarkSurface, minTextContrast)
        val onBusy = pickAccessibleOnColorArgb(busy, canonical.onErrorArgb, minTextContrast)

        val offline = ensureMinContrastOnDarkArgb(canonical.inkSecondaryArgb, brightestDarkSurface, minTextContrast)
        val error = ensureMinContrastOnDarkArgb(rawError, brightestDarkSurface, minTextContrast)

        val voiceLive = ensureMinContrastOnDarkArgb(rawOk, brightestDarkSurface, minTextContrast)
        val onVoiceLive = pickAccessibleOnColorArgb(voiceLive, canonical.onOkArgb, minTextContrast)

        val positive = ensureMinContrastOnDarkArgb(rawOk, brightestDarkSurface, minTextContrast)
        val onPositive = pickAccessibleOnColorArgb(positive, canonical.onOkArgb, minTextContrast)

        val confirm = ensureMinContrastOnDarkArgb(rawOk, brightestDarkSurface, minTextContrast)
        val onConfirm = pickAccessibleOnColorArgb(confirm, canonical.onOkArgb, minTextContrast)

        val active = ensureMinContrastOnDarkArgb(rawOk, brightestDarkSurface, minTextContrast)
        val onActive = pickAccessibleOnColorArgb(active, canonical.onOkArgb, minTextContrast)

        val voiceMuted = ensureDarkSurfaceArgb(canonical.surfaceVariantArgb, maxMutedLuminance)
        val onVoiceMuted = pickAccessibleOnColorArgb(voiceMuted, textPrimary, minTextContrast)

        val danger = if (max(
                contrastRatio(GeneratedWearDesignTokens.ON_DARK_ARGB, rawError),
                contrastRatio(GeneratedWearDesignTokens.ON_LIGHT_ARGB, rawError),
            ) >= minTextContrast
        ) {
            rawError
        } else {
            ensureMinContrastOnDarkArgb(rawError, brightestDarkSurface, minTextContrast)
        }
        val onDanger = pickAccessibleOnColorArgb(danger, canonical.onErrorArgb, minTextContrast)

        val rawAmbient = canonical.ambientAod
        val ambientMinContrast = max(rawAmbient.minTextContrastRatio, 4.5)
        val resolvedAmbient = WearResolvedAmbientAod(
            lowBitColorBudget = rawAmbient.lowBitColorBudget,
            maxOnPixelRatio = rawAmbient.maxOnPixelRatio,
            maxLuminance = rawAmbient.maxLuminance,
            textArgb = ensureMinContrastOnDarkArgb(
                foregroundArgb = rawAmbient.textArgb,
                backgroundArgb = tileBg,
                minContrast = ambientMinContrast,
            ),
            accentArgb = ensureMinContrastOnDarkArgb(
                foregroundArgb = rawAmbient.accentArgb,
                backgroundArgb = tileBg,
                minContrast = ambientMinContrast,
            ),
            minTextContrastRatio = rawAmbient.minTextContrastRatio,
        )

        return WearResolvedPalette(
            paletteKey = canonical.key,
            tileBackgroundArgb = tileBg,
            cardSurfaceArgb = cardSurface,
            chipSurfaceArgb = chipSurface,
            chipDisabledArgb = chipDisabled,
            outlineArgb = outline,
            primaryArgb = primary,
            onPrimaryArgb = onPrimary,
            primaryContainerArgb = primaryContainer,
            onPrimaryContainerArgb = onPrimaryContainer,
            secondaryArgb = secondary,
            onSecondaryArgb = onSecondary,
            onlineArgb = online,
            awayArgb = away,
            onAwayArgb = onAway,
            busyArgb = busy,
            onBusyArgb = onBusy,
            offlineArgb = offline,
            errorArgb = error,
            textPrimaryArgb = textPrimary,
            textSecondaryArgb = textSecondary,
            voiceLiveArgb = voiceLive,
            onVoiceLiveArgb = onVoiceLive,
            positiveArgb = positive,
            onPositiveArgb = onPositive,
            confirmArgb = confirm,
            onConfirmArgb = onConfirm,
            activeArgb = active,
            onActiveArgb = onActive,
            voiceMutedArgb = voiceMuted,
            onVoiceMutedArgb = onVoiceMuted,
            dangerArgb = danger,
            onDangerArgb = onDanger,
            surfaceElevationBounds = bounds,
            ambientAod = resolvedAmbient,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
    }

    @ColorInt
    fun statusArgb(connected: Boolean, presenceStatus: PresenceStatus): Int = DEFAULT.statusArgb(connected, presenceStatus)

    fun statusColor(connected: Boolean, presenceStatus: PresenceStatus): Color = DEFAULT.statusColor(connected, presenceStatus)

    internal fun contrastRatio(@ColorInt foregroundArgb: Int, @ColorInt backgroundArgb: Int): Double {
        val l1 = relativeLuminance(foregroundArgb)
        val l2 = relativeLuminance(backgroundArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    internal fun relativeLuminance(@ColorInt argb: Int): Double {
        val r = linearizeChannel(((argb shr 16) and CHANNEL_MASK) / 255.0)
        val g = linearizeChannel(((argb shr 8) and CHANNEL_MASK) / 255.0)
        val b = linearizeChannel((argb and CHANNEL_MASK) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearizeChannel(channel: Double): Double = if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

    private fun cvdOkAnchor(mode: WearColorVisionMode): Int? = when (mode) {
        WearColorVisionMode.OFF -> null
        WearColorVisionMode.PROTANOPIA, WearColorVisionMode.DEUTERANOPIA -> RG_OK_DARK_ARGB
        WearColorVisionMode.TRITANOPIA -> TRITAN_OK_DARK_ARGB
    }

    private fun cvdWarnAnchor(mode: WearColorVisionMode): Int? = when (mode) {
        WearColorVisionMode.OFF -> null
        WearColorVisionMode.PROTANOPIA, WearColorVisionMode.DEUTERANOPIA -> RG_WARN_DARK_ARGB
        WearColorVisionMode.TRITANOPIA -> TRITAN_WARN_DARK_ARGB
    }

    private fun cvdErrorAnchor(mode: WearColorVisionMode): Int? = when (mode) {
        WearColorVisionMode.OFF -> null
        WearColorVisionMode.PROTANOPIA, WearColorVisionMode.DEUTERANOPIA -> RG_ERROR_DARK_ARGB
        WearColorVisionMode.TRITANOPIA -> TRITAN_ERROR_DARK_ARGB
    }

    private fun cvdInfoAnchor(mode: WearColorVisionMode): Int? = when (mode) {
        WearColorVisionMode.OFF -> null
        WearColorVisionMode.PROTANOPIA, WearColorVisionMode.DEUTERANOPIA -> RG_INFO_DARK_ARGB
        WearColorVisionMode.TRITANOPIA -> TRITAN_INFO_DARK_ARGB
    }

    @ColorInt
    private fun pickDistinctBusyCandidate(
        @ColorInt errorArgb: Int,
        @ColorInt infoArgb: Int,
        @ColorInt secondaryArgb: Int,
        @ColorInt awayArgb: Int,
        @ColorInt surfaceArgb: Int,
        minContrast: Double = MIN_AA_CONTRAST,
    ): Int {
        val candidates = listOf(errorArgb, infoArgb, secondaryArgb)
        for (candidate in candidates) {
            val adjusted = ensureMinContrastOnDarkArgb(candidate, surfaceArgb, minContrast)
            if (isVisuallyDistinct(adjusted, awayArgb)) {
                return adjusted
            }
        }
        // Fallback for monochrome themes: shift red/blue balance away from the amber/warn channel.
        val r = ((awayArgb shr 16) and CHANNEL_MASK)
        val g = ((awayArgb shr 8) and CHANNEL_MASK)
        val b = (awayArgb and CHANNEL_MASK)
        val shifted = packRgb(
            r = (r + 48).coerceAtMost(255),
            g = (g - 72).coerceAtLeast(40),
            b = (b + 96).coerceAtMost(255),
        )
        return ensureMinContrastOnDarkArgb(shifted, surfaceArgb, minContrast)
    }

    private fun isVisuallyDistinct(@ColorInt a: Int, @ColorInt b: Int): Boolean {
        val dr = abs(((a shr 16) and CHANNEL_MASK) - ((b shr 16) and CHANNEL_MASK))
        val dg = abs(((a shr 8) and CHANNEL_MASK) - ((b shr 8) and CHANNEL_MASK))
        val db = abs((a and CHANNEL_MASK) - (b and CHANNEL_MASK))
        return (dr + dg + db) >= 48
    }

    @ColorInt
    private fun ensureDarkSurfaceArgb(@ColorInt surfaceArgb: Int, maxLuminance: Double): Int {
        if (relativeLuminance(surfaceArgb) <= maxLuminance) return surfaceArgb
        var lo = 0.0
        var hi = 1.0
        var best = GeneratedWearDesignTokens.OLED_BACKGROUND_ARGB
        repeat(14) {
            val mid = (lo + hi) * 0.5
            val candidate = blendArgb(surfaceArgb, GeneratedWearDesignTokens.OLED_BACKGROUND_ARGB, mid)
            if (relativeLuminance(candidate) <= maxLuminance) {
                best = candidate
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    @ColorInt
    private fun ensureMinContrastOnDarkArgb(
        @ColorInt foregroundArgb: Int,
        @ColorInt backgroundArgb: Int,
        minContrast: Double = MIN_AA_CONTRAST,
    ): Int {
        if (contrastRatio(foregroundArgb, backgroundArgb) >= minContrast) {
            return foregroundArgb
        }
        var lo = 0.0
        var hi = 1.0
        var best = GeneratedWearDesignTokens.ON_DARK_ARGB
        repeat(14) {
            val mid = (lo + hi) * 0.5
            val candidate = blendArgb(foregroundArgb, GeneratedWearDesignTokens.ON_DARK_ARGB, mid)
            if (contrastRatio(candidate, backgroundArgb) >= minContrast) {
                best = candidate
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    @ColorInt
    private fun pickAccessibleOnColorArgb(
        @ColorInt containerArgb: Int,
        @ColorInt preferredArgb: Int,
        minContrast: Double = MIN_AA_CONTRAST,
    ): Int {
        if (contrastRatio(preferredArgb, containerArgb) >= minContrast) {
            return preferredArgb
        }
        val onDark = GeneratedWearDesignTokens.ON_DARK_ARGB
        val onLight = GeneratedWearDesignTokens.ON_LIGHT_ARGB
        return if (contrastRatio(onDark, containerArgb) >= contrastRatio(onLight, containerArgb)) {
            onDark
        } else {
            onLight
        }
    }

    @ColorInt
    private fun blendArgb(@ColorInt from: Int, @ColorInt to: Int, fraction: Double): Int {
        val f = fraction.coerceIn(0.0, 1.0)
        val r = (((from shr 16) and CHANNEL_MASK) * (1.0 - f) + ((to shr 16) and CHANNEL_MASK) * f).roundToInt()
        val g = (((from shr 8) and CHANNEL_MASK) * (1.0 - f) + ((to shr 8) and CHANNEL_MASK) * f).roundToInt()
        val b = ((from and CHANNEL_MASK) * (1.0 - f) + (to and CHANNEL_MASK) * f).roundToInt()
        return packRgb(r, g, b)
    }

    @ColorInt
    private fun packRgb(r: Int, g: Int, b: Int): Int = ALPHA_OPAQUE or ((r and CHANNEL_MASK) shl 16) or ((g and CHANNEL_MASK) shl 8) or (b and CHANNEL_MASK)
}
