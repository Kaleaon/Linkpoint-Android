package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.requiresOpaqueChrome
import app.linkpoint.viewer.theme.resolveFeedbackCardChrome
import app.linkpoint.viewer.theme.subtleContainerTint

@Immutable
internal data class NotificationCardSurfaceStyle(
    val containerColor: Color,
    val border: BorderStroke?,
    val accentBarColor: Color?,
)

private fun resolveSubtleSuccessCardBg(
    colorScheme: ColorScheme,
    successColor: Color,
): Color {
    val baseSuccess = successColor.copy(alpha = 1f)
    val backdrops = listOf(colorScheme.surface, colorScheme.surfaceContainerHigh)
    val foregrounds = listOf(
        colorScheme.onSurface,
        colorScheme.onSurfaceVariant,
        colorScheme.primary,
    )
    var candidateAlpha = 0.16f
    while (candidateAlpha > 0f) {
        val tint = baseSuccess.copy(alpha = candidateAlpha)
        val meetsAa = backdrops.all { bg ->
            val composited = ColorContrast.compositeOver(tint, bg)
            foregrounds.all { fg -> ColorContrast.contrastRatio(fg, composited) >= ColorContrast.WCAG_AA_TEXT }
        }
        if (meetsAa) {
            return ColorContrast.compositeOver(tint, colorScheme.surfaceContainerHigh)
        }
        candidateAlpha -= 0.02f
    }
    return colorScheme.surfaceContainerHigh
}

internal fun resolveNotificationCardSurfaceStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isActive: Boolean,
    isUnread: Boolean,
    isCautionCard: Boolean,
    alertSeverity: NotificationAlertSeverity?,
    successColor: Color = colorScheme.secondary,
): NotificationCardSurfaceStyle {
    val severityAccentColor = when (alertSeverity) {
        NotificationAlertSeverity.CRITICAL -> colorScheme.error
        NotificationAlertSeverity.WARNING -> colorScheme.tertiary
        NotificationAlertSeverity.SUCCESS -> successColor
        NotificationAlertSeverity.INFO -> colorScheme.primary
        null -> null
    }
    if (look.look.card == CardStyle.QUIET || look.look.card == CardStyle.RULE) {
        val ruleAccent = when {
            isCautionCard && isActive -> colorScheme.error
            severityAccentColor != null && isActive -> severityAccentColor
            isUnread -> colorScheme.primary
            else -> null
        }
        return NotificationCardSurfaceStyle(
            containerColor = Color.Transparent,
            border = null,
            accentBarColor = ruleAccent,
        )
    }
    val opaqueChrome = look.requiresOpaqueChrome()
    val cardBg = when {
        (isCautionCard || alertSeverity == NotificationAlertSeverity.CRITICAL) && isActive -> {
            colorScheme.subtleContainerTint(
                ContainerTone.ERROR,
                highContrast = look.highContrast,
                opaqueChrome = opaqueChrome,
            )
        }

        alertSeverity == NotificationAlertSeverity.WARNING && isActive -> {
            colorScheme.subtleContainerTint(
                ContainerTone.TERTIARY,
                highContrast = look.highContrast,
                opaqueChrome = opaqueChrome,
            )
        }

        alertSeverity == NotificationAlertSeverity.SUCCESS && isActive -> {
            resolveSubtleSuccessCardBg(colorScheme, successColor)
        }

        alertSeverity == NotificationAlertSeverity.INFO && isActive -> {
            colorScheme.subtleContainerTint(
                ContainerTone.PRIMARY,
                highContrast = look.highContrast,
                opaqueChrome = opaqueChrome,
            )
        }

        !isActive -> colorScheme.surfaceContainerLow

        else -> colorScheme.surfaceContainerHigh
    }
    if (look.look.card == CardStyle.TONAL && !look.highContrast) {
        return NotificationCardSurfaceStyle(
            containerColor = cardBg,
            border = null,
            accentBarColor = null,
        )
    }
    if (look.look.card == CardStyle.FLAT) {
        val rawAccentColor = when {
            isCautionCard && isActive -> colorScheme.error
            severityAccentColor != null && isActive -> severityAccentColor
            isUnread -> colorScheme.primary
            else -> null
        }
        val effectiveCardBg = ColorContrast.compositeOver(cardBg, colorScheme.background)
        val resolvedAccentColor = rawAccentColor?.let { raw ->
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = raw,
                bg1 = colorScheme.background,
                bg2 = effectiveCardBg,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
        } ?: Color.Transparent
        return NotificationCardSurfaceStyle(
            containerColor = cardBg,
            border = null,
            accentBarColor = resolvedAccentColor,
        )
    }
    val hasActiveAccent = (isCautionCard && isActive) ||
        (severityAccentColor != null && isActive) ||
        isUnread
    val accentColor = when {
        isCautionCard && isActive -> colorScheme.error
        severityAccentColor != null && isActive -> severityAccentColor
        isUnread -> colorScheme.primary
        else -> colorScheme.outlineVariant
    }
    val nonBrutalistBorderColor = when {
        isCautionCard && isActive -> colorScheme.error
        severityAccentColor != null && isActive -> severityAccentColor.copy(alpha = 0.6f)
        isUnread -> colorScheme.primary
        else -> colorScheme.outlineVariant
    }
    val nonBrutalistBorderWidth = if (isActive) 1.dp else 0.5.dp
    val feedbackChrome = resolveFeedbackCardChrome(
        look = look,
        colorScheme = colorScheme,
        accentColor = accentColor,
        isActive = hasActiveAccent,
        containerColor = cardBg,
        nonBrutalistBorderColor = nonBrutalistBorderColor,
        nonBrutalistBorderWidth = nonBrutalistBorderWidth,
        requireCardBorder = false,
    )
    return NotificationCardSurfaceStyle(
        containerColor = cardBg,
        border = feedbackChrome.border,
        accentBarColor = null,
    )
}
