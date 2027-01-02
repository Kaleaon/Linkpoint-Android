package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.brutalistAwareBorderColor
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens

@Immutable
data class ChatTranscriptRowVisuals(
    val surfaceStyle: ChatTranscriptRowSurfaceStyle,
    val effectiveBodyColor: Color,
)

fun resolveChatTranscriptRowVisuals(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    resolvedAlertStyle: ResolvedKeywordAlertStyle,
    isKeywordMatch: Boolean,
    isHistorical: Boolean,
    isOutgoing: Boolean,
    isActiveSearchMessage: Boolean,
    customBodyColor: Color? = null,
    highContrast: Boolean = look.highContrast,
): ChatTranscriptRowVisuals {
    val pipBoyTokens = if (look.isCommandPromptChrome) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = colorScheme,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST
    val bubbleBg = when {
        isKeywordMatch && isHistorical -> resolvedAlertStyle.historicalBubbleSurface
        isKeywordMatch -> resolvedAlertStyle.bubbleSurface
        pipBoyTokens != null && isOutgoing && isHistorical -> pipBoyTokens.outgoingHistoricalRowFill
        pipBoyTokens != null && isOutgoing -> pipBoyTokens.outgoingLiveRowFill
        pipBoyTokens != null && isHistorical -> pipBoyTokens.incomingHistoricalRowFill
        pipBoyTokens != null -> pipBoyTokens.incomingLiveRowFill
        isHistorical && isOutgoing -> colorScheme.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.12f, highContrast = look.highContrast, brutalist = isBrutalist)
        isHistorical -> colorScheme.surfaceContainerLow
        isOutgoing -> colorScheme.subtleContainerTint(ContainerTone.PRIMARY, highContrast = look.highContrast, brutalist = isBrutalist)
        else -> colorScheme.surfaceContainer
    }
    val bubbleBorder = resolveTranscriptBubbleBorder(
        colorScheme = colorScheme,
        resolvedAlertStyle = resolvedAlertStyle,
        isKeywordMatch = isKeywordMatch,
        isHistorical = isHistorical,
        isOutgoing = isOutgoing,
        isCommandPromptChrome = look.isCommandPromptChrome,
        highContrast = look.highContrast,
        brutalist = isBrutalist,
    )
    val surfaceStyle = resolveChatTranscriptRowSurfaceStyle(
        look = look,
        colorScheme = colorScheme,
        bubbleBg = bubbleBg,
        bubbleBorder = bubbleBorder,
        resolvedAlertStyle = resolvedAlertStyle,
        isKeywordMatch = isKeywordMatch,
        isHistorical = isHistorical,
        isActiveSearchMessage = isActiveSearchMessage,
        isOutgoing = isOutgoing,
    )
    val effectiveSurface = when {
        surfaceStyle.containerColor == Color.Transparent -> colorScheme.surface
        surfaceStyle.containerColor.alpha < 1f -> ColorContrast.compositeOver(surfaceStyle.containerColor, colorScheme.surface)
        else -> surfaceStyle.containerColor
    }
    return ChatTranscriptRowVisuals(
        surfaceStyle = surfaceStyle,
        effectiveBodyColor = resolveEffectiveTranscriptBodyColor(
            look = look,
            colorScheme = colorScheme,
            resolvedAlertStyle = resolvedAlertStyle,
            isKeywordMatch = isKeywordMatch,
            isHistorical = isHistorical,
            customBodyColor = customBodyColor,
            effectiveSurface = effectiveSurface,
            highContrast = highContrast,
        ),
    )
}

@Immutable
data class ChatTranscriptRowSurfaceStyle(
    val containerColor: Color,
    val border: BorderStroke?,
    val bottomRuleWidth: Dp,
    val bottomRuleColor: Color,
    val startAccentBarWidth: Dp,
    val startAccentBarColor: Color,
    val borderColor: Color? = null,
) {
    val useDefaultBorder: Boolean
        get() = bottomRuleWidth == 0.dp && startAccentBarWidth == 0.dp
}

fun resolveChatTranscriptRowSurfaceStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    bubbleBg: Color,
    bubbleBorder: Color,
    resolvedAlertStyle: ResolvedKeywordAlertStyle,
    isKeywordMatch: Boolean,
    isHistorical: Boolean,
    isActiveSearchMessage: Boolean,
    isOutgoing: Boolean = false,
): ChatTranscriptRowSurfaceStyle {
    if (look.look.card == CardStyle.QUIET) {
        val baseRuleWidth = look.cardBottomRuleWidth.coerceAtLeast(1.dp)
        return when {
            isActiveSearchMessage -> {
                val activeAccent = ColorContrast.ensureMinContrast(
                    fg = colorScheme.secondary,
                    bg = colorScheme.surface,
                    minRatio = look.chromeFloor,
                )
                ChatTranscriptRowSurfaceStyle(
                    containerColor = Color.Transparent,
                    border = null,
                    bottomRuleWidth = 2.dp,
                    bottomRuleColor = activeAccent,
                    startAccentBarWidth = 3.dp,
                    startAccentBarColor = activeAccent,
                )
            }

            isKeywordMatch -> {
                val rawAlertAccent = if (isHistorical) {
                    resolvedAlertStyle.historicalBubbleBorder
                } else {
                    resolvedAlertStyle.bubbleBorder
                }
                val alertAccent = ColorContrast.ensureMinContrast(
                    fg = rawAlertAccent,
                    bg = colorScheme.surface,
                    minRatio = look.chromeFloor,
                )
                ChatTranscriptRowSurfaceStyle(
                    containerColor = Color.Transparent,
                    border = null,
                    bottomRuleWidth = baseRuleWidth,
                    bottomRuleColor = alertAccent,
                    startAccentBarWidth = 3.dp,
                    startAccentBarColor = alertAccent,
                )
            }

            else -> ChatTranscriptRowSurfaceStyle(
                containerColor = Color.Transparent,
                border = null,
                bottomRuleWidth = baseRuleWidth,
                bottomRuleColor = look.headerDividerColor,
                startAccentBarWidth = 0.dp,
                startAccentBarColor = Color.Transparent,
            )
        }
    }

    if (look.look.card == CardStyle.FLAT) {
        val accentBarWidth = look.cardAccentBarWidth.coerceAtLeast(4.dp)
        val rawAccentColor = when {
            isActiveSearchMessage -> colorScheme.secondary

            isKeywordMatch -> if (isHistorical) {
                resolvedAlertStyle.historicalBubbleBorder
            } else {
                resolvedAlertStyle.bubbleBorder
            }

            isOutgoing -> look.cardAccentBarColor

            else -> null
        }
        val effectiveBubbleBg = ColorContrast.compositeOver(bubbleBg, colorScheme.background)
        val resolvedAccentColor = rawAccentColor?.let { raw ->
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = raw,
                bg1 = colorScheme.background,
                bg2 = effectiveBubbleBg,
                minRatio = look.chromeFloor,
            )
        } ?: Color.Transparent
        return ChatTranscriptRowSurfaceStyle(
            containerColor = bubbleBg,
            border = null,
            bottomRuleWidth = 0.dp,
            bottomRuleColor = Color.Transparent,
            startAccentBarWidth = if (rawAccentColor != null) accentBarWidth else 0.dp,
            startAccentBarColor = resolvedAccentColor,
        )
    }

    if (look.look.card == CardStyle.RULE) {
        val ruleAccent = when {
            isActiveSearchMessage -> colorScheme.secondary

            isKeywordMatch -> if (isHistorical) {
                resolvedAlertStyle.historicalBubbleBorder
            } else {
                resolvedAlertStyle.bubbleBorder
            }

            else -> null
        }
        return ChatTranscriptRowSurfaceStyle(
            containerColor = look.cardSurface,
            border = null,
            bottomRuleWidth = 0.dp,
            bottomRuleColor = Color.Transparent,
            startAccentBarWidth = 0.dp,
            startAccentBarColor = Color.Transparent,
            borderColor = ruleAccent,
        )
    }

    val borderWidth = if (isActiveSearchMessage || (look.isCommandPromptChrome && isKeywordMatch)) {
        look.emphasisBorderWidth()
    } else {
        look.controlBorderWidth.coerceAtLeast(1.dp)
    }
    val borderColor = if (isActiveSearchMessage) colorScheme.secondary else bubbleBorder
    return ChatTranscriptRowSurfaceStyle(
        containerColor = bubbleBg,
        border = if (look.isCommandPromptChrome && !isActiveSearchMessage && !look.highContrast) {
            // Preserve the exact PipBoy runtime token color: enforceContrast = false
            // returns it unclamped instead of contrast-clamping its alpha away
            // from the pinned token value.
            look.borderStroke(color = borderColor, width = borderWidth, enforceContrast = false)
        } else {
            look.borderStroke(
                color = borderColor,
                width = borderWidth,
                containerColor = if (look.highContrast) bubbleBg else null,
                extraBackgrounds = if (look.highContrast) listOf(colorScheme.background) else emptyList(),
            )
        },
        bottomRuleWidth = 0.dp,
        bottomRuleColor = Color.Transparent,
        startAccentBarWidth = 0.dp,
        startAccentBarColor = Color.Transparent,
    )
}

fun resolveQueuedChatRowSurfaceStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    rawAccentColor: Color,
    bubbleBg: Color,
    bubbleBorder: Color,
): ChatTranscriptRowSurfaceStyle {
    if (look.look.card == CardStyle.QUIET) {
        val accentBarColor = ColorContrast.ensureMinContrast(
            fg = rawAccentColor,
            bg = colorScheme.surface,
            minRatio = look.chromeFloor,
        )
        val bottomRuleColor = ColorContrast.ensureMinContrast(
            fg = look.headerDividerColor,
            bg = colorScheme.surface,
            minRatio = look.chromeFloor,
        )
        return ChatTranscriptRowSurfaceStyle(
            containerColor = Color.Transparent,
            border = null,
            bottomRuleWidth = look.cardBottomRuleWidth.coerceAtLeast(1.dp),
            bottomRuleColor = bottomRuleColor,
            startAccentBarWidth = 3.dp,
            startAccentBarColor = accentBarColor,
        )
    }
    if (look.look.card == CardStyle.RULE) {
        return ChatTranscriptRowSurfaceStyle(
            containerColor = look.cardSurface,
            border = null,
            bottomRuleWidth = 0.dp,
            bottomRuleColor = Color.Transparent,
            startAccentBarWidth = 0.dp,
            startAccentBarColor = Color.Transparent,
            borderColor = rawAccentColor,
        )
    }
    if (look.isCommandPromptChrome) {
        val pipBoyTokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = colorScheme,
            highContrast = look.highContrast,
        )
        val rowFill = pipBoyTokens.outgoingLiveRowFill
        val borderColor = ColorContrast.ensureMinContrastAgainstBoth(
            fg = rawAccentColor,
            bg1 = colorScheme.background,
            bg2 = rowFill,
            minRatio = ColorContrast.chromeFloor(look.highContrast),
        )
        val borderWidth = look.controlBorderWidth.coerceAtLeast(1.dp)
        return ChatTranscriptRowSurfaceStyle(
            containerColor = rowFill,
            border = look.borderStroke(
                color = borderColor,
                width = borderWidth,
                enforceContrast = false,
            ),
            bottomRuleWidth = 0.dp,
            bottomRuleColor = Color.Transparent,
            startAccentBarWidth = 0.dp,
            startAccentBarColor = Color.Transparent,
        )
    }
    return ChatTranscriptRowSurfaceStyle(
        containerColor = bubbleBg,
        border = null,
        bottomRuleWidth = 0.dp,
        bottomRuleColor = Color.Transparent,
        startAccentBarWidth = 0.dp,
        startAccentBarColor = Color.Transparent,
        borderColor = bubbleBorder,
    )
}

fun resolveTranscriptBubbleBorder(
    colorScheme: ColorScheme,
    resolvedAlertStyle: ResolvedKeywordAlertStyle,
    isKeywordMatch: Boolean,
    isHistorical: Boolean,
    isOutgoing: Boolean,
    isCommandPromptChrome: Boolean = false,
    highContrast: Boolean = false,
    brutalist: Boolean = false,
): Color = when {
    isKeywordMatch && isHistorical -> resolvedAlertStyle.historicalBubbleBorder

    isKeywordMatch -> resolvedAlertStyle.bubbleBorder

    isCommandPromptChrome -> {
        val tokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = colorScheme,
            highContrast = highContrast,
        )
        when {
            isOutgoing && isHistorical -> tokens.outgoingHistoricalRowBorder
            isOutgoing -> tokens.outgoingLiveRowBorder
            else -> tokens.incomingRowBorder
        }
    }

    isHistorical && isOutgoing -> colorScheme.brutalistAwareBorderColor(
        color = colorScheme.primary,
        alpha = 0.24f,
        brutalist = brutalist,
        highContrast = highContrast,
    )

    isHistorical -> colorScheme.outlineVariant

    isOutgoing -> colorScheme.brutalistAwareBorderColor(
        color = colorScheme.primary,
        alpha = 0.35f,
        brutalist = brutalist,
        highContrast = highContrast,
    )

    else -> colorScheme.outlineVariant
}

fun resolveEffectiveTranscriptBodyColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    resolvedAlertStyle: ResolvedKeywordAlertStyle,
    isKeywordMatch: Boolean,
    isHistorical: Boolean,
    customBodyColor: Color? = null,
    effectiveSurface: Color = colorScheme.surfaceContainer,
    highContrast: Boolean = look.highContrast,
): Color {
    if (isKeywordMatch) {
        val alertBodyColor = if (isHistorical) {
            resolvedAlertStyle.historicalBodyText
        } else {
            resolvedAlertStyle.bodyText
        }
        return if (look.look.card == CardStyle.QUIET || look.look.card == CardStyle.RULE) {
            ColorContrast.ensureMinContrast(
                fg = alertBodyColor,
                bg = colorScheme.surface,
                minRatio = ColorContrast.textFloor(highContrast),
            )
        } else {
            alertBodyColor
        }
    }
    if (customBodyColor != null) {
        val bg = when {
            look.look.card == CardStyle.QUIET || look.look.card == CardStyle.RULE -> colorScheme.surface
            effectiveSurface == Color.Transparent -> colorScheme.surface
            effectiveSurface.alpha < 1f -> ColorContrast.compositeOver(effectiveSurface, colorScheme.surface)
            else -> effectiveSurface
        }
        return ColorContrast.ensureMinContrast(
            fg = customBodyColor,
            bg = bg,
            minRatio = ColorContrast.textFloor(highContrast),
        )
    }
    return if (isHistorical) {
        colorScheme.onSurface.copy(alpha = 0.86f)
    } else {
        colorScheme.onSurface
    }
}

fun Modifier.chatTranscriptRowDecoration(
    rowSurfaceStyle: ChatTranscriptRowSurfaceStyle,
): Modifier = if (rowSurfaceStyle.bottomRuleWidth > 0.dp || rowSurfaceStyle.startAccentBarWidth > 0.dp) {
    drawWithContent {
        drawContent()
        if (
            rowSurfaceStyle.startAccentBarWidth > 0.dp &&
            rowSurfaceStyle.startAccentBarColor != Color.Transparent
        ) {
            val barPx = rowSurfaceStyle.startAccentBarWidth.toPx()
            val xOffset = if (layoutDirection == LayoutDirection.Rtl) size.width - barPx else 0f
            drawRect(
                color = rowSurfaceStyle.startAccentBarColor,
                topLeft = Offset(xOffset, 0f),
                size = Size(barPx, size.height),
            )
        }
        if (
            rowSurfaceStyle.bottomRuleWidth > 0.dp &&
            rowSurfaceStyle.bottomRuleColor != Color.Transparent
        ) {
            val rulePx = rowSurfaceStyle.bottomRuleWidth.toPx()
            drawRect(
                color = rowSurfaceStyle.bottomRuleColor,
                topLeft = Offset(0f, size.height - rulePx),
                size = Size(size.width, rulePx),
            )
        }
    }
} else {
    this
}
