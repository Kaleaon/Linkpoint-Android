package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * Immutable feedback card chrome tokens shared by state blocks (`LinkpointStateBlock`),
 * inline status banners (`LinkpointInlineStatusBanner`), and notification cards
 * (`resolveNotificationCardSurfaceStyle`).
 *
 * Pure JVM-testable (no Android framework calls). When [ResolvedLook.usesWireframeChromePolicy]
 * is active ([ChromeProfile.BRUTALIST] and [ChromeProfile.TERMINAL_CRT]), enforces:
 * - Opaque (`look.controlBorderWidth`, `alpha == 1.0f`) card borders meeting WCAG 2.2 AA
 *   contrast (`>= 3.0:1`, `>= 4.5:1` in high-contrast mode).
 * - Opaque flat icon-box surface fill with an opaque framed border ([iconBoxBorder]) and
 *   WCAG AA contrasting [iconTint] (`>= 4.5:1`, `>= 7.0:1` in high-contrast mode).
 * - Uppercase monospace header typography (`look.monoFontFamily`, `look.headerLetterSpacing`)
 *   matching wireframe header conventions.
 *
 * Metro ([CardStyle.FLAT]) applies lowercase [FontWeight.Light] header typography with
 * `look.headerLetterSpacing`. Other non-wireframe layout packs preserve their existing subtle
 * icon-box fills, border policies, and unmodified title typography.
 */
@Immutable
data class FeedbackCardChrome(
    val border: BorderStroke?,
    val iconBoxContainerColor: Color,
    val iconBoxBorder: BorderStroke?,
    val iconTint: Color,
    val headerTitleStyle: TextStyle,
    val formatTitle: (String) -> String,
)

private const val NON_BRUTALIST_ICON_BOX_ALPHA: Float = 0.14f

/**
 * Resolves immutable border, icon-box, and header-title tokens for feedback and notification
 * cards from [look], [colorScheme], [accentColor], and [isActive].
 */
fun resolveFeedbackCardChrome(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    accentColor: Color,
    isActive: Boolean = true,
    containerColor: Color? = null,
    extraBackgrounds: List<Color> = emptyList(),
    nonBrutalistBorderColor: Color? = null,
    nonBrutalistBorderWidth: Dp? = null,
    requireCardBorder: Boolean = true,
    baseTitleStyle: TextStyle = TextStyle.Default,
): FeedbackCardChrome {
    if (look.usesWireframeChromePolicy) {
        val inactiveBorderColor = look.wireframeInactiveBorderColor(colorScheme).copy(alpha = 1f)
        val opaqueAccent = if (accentColor == Color.Transparent || accentColor == Color.Unspecified) {
            inactiveBorderColor
        } else {
            accentColor.copy(alpha = 1f)
        }
        val rawBorderColor = if (isActive) {
            opaqueAccent
        } else {
            inactiveBorderColor
        }
        val border = look.borderStroke(
            color = rawBorderColor,
            width = look.controlBorderWidth,
            containerColor = containerColor,
            extraBackgrounds = extraBackgrounds,
            clampOpaque = true,
        )
        val iconBoxContainerColor = colorScheme.surfaceContainerLowest.copy(alpha = 1f)
        val iconBoxExtraBackgrounds = buildList {
            containerColor?.let(::add)
            addAll(extraBackgrounds)
        }
        val iconBoxBorder = look.borderStroke(
            color = rawBorderColor,
            width = look.controlBorderWidth,
            containerColor = iconBoxContainerColor,
            extraBackgrounds = iconBoxExtraBackgrounds,
            clampOpaque = true,
        )
        val iconTint = ColorContrast.ensureMinContrast(
            fg = opaqueAccent,
            bg = iconBoxContainerColor,
            minRatio = look.textFloor,
        )
        val headerTitleStyle = baseTitleStyle.copy(
            fontFamily = look.monoFontFamily,
            letterSpacing = look.headerLetterSpacing.sp,
        )
        val formatTitle: (String) -> String = if (look.uppercaseLabels) {
            { title -> title.uppercase() }
        } else {
            { title -> title }
        }
        return FeedbackCardChrome(
            border = border,
            iconBoxContainerColor = iconBoxContainerColor,
            iconBoxBorder = iconBoxBorder,
            iconTint = iconTint,
            headerTitleStyle = headerTitleStyle,
            formatTitle = formatTitle,
        )
    }

    val border = if (!requireCardBorder || look.cardBorder != null) {
        val resolvedColor = nonBrutalistBorderColor ?: if (isActive) {
            accentColor
        } else {
            colorScheme.outlineVariant
        }
        val resolvedWidth = nonBrutalistBorderWidth ?: look.controlBorderWidth
        look.borderStroke(color = resolvedColor, width = resolvedWidth)
    } else {
        null
    }
    val (iconBoxContainerColor, iconTint) = if (accentColor != Color.Transparent && accentColor != Color.Unspecified) {
        val rawSurface = containerColor ?: look.cardContrastSurface
        val cardBackdrops = look.cardContrastBackdrops
        val backdrops = buildList {
            if (rawSurface.alpha < 1f) {
                for (cardBg in cardBackdrops) {
                    add(ColorContrast.compositeOver(rawSurface, cardBg))
                }
            } else {
                add(rawSurface)
            }
            addAll(cardBackdrops)
            add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
            for (extraBg in extraBackgrounds) {
                if (extraBg.alpha < 1f) {
                    for (cardBg in cardBackdrops) {
                        add(ColorContrast.compositeOver(extraBg, cardBg))
                    }
                } else {
                    add(extraBg)
                }
            }
        }
        val resolved = resolveTintedSurfaceText(
            tintColor = accentColor,
            tintAlpha = NON_BRUTALIST_ICON_BOX_ALPHA,
            backdrops = backdrops,
            preferredContentColor = accentColor,
            highContrast = look.highContrast,
        )
        resolved.containerColor to resolved.contentColor
    } else {
        accentColor.copy(alpha = NON_BRUTALIST_ICON_BOX_ALPHA) to accentColor
    }
    val isMetro = look.look.card == CardStyle.FLAT
    val headerTitleStyle = if (isMetro) {
        baseTitleStyle.copy(
            fontWeight = FontWeight.Light,
            letterSpacing = look.headerLetterSpacing.sp,
        )
    } else {
        baseTitleStyle
    }
    val formatTitle: (String) -> String = if (isMetro) {
        { title -> title.lowercase() }
    } else {
        { title -> title }
    }
    return FeedbackCardChrome(
        border = border,
        iconBoxContainerColor = iconBoxContainerColor,
        iconBoxBorder = null,
        iconTint = iconTint,
        headerTitleStyle = headerTitleStyle,
        formatTitle = formatTitle,
    )
}
