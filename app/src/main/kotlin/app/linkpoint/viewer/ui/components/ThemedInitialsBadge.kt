package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale

/** Default upper scale multiplier for [scaledAvatarSize] (matches WCAG 2.2 200% resize target). */
const val DEFAULT_MAX_AVATAR_FONT_SCALE: Float = 2.0f

/**
 * Computes a font-scale-adaptive square avatar or badge minimum dimension.
 *
 * Returns [baseSize] unchanged when [fontScale] is `<= 1.0f` or non-finite, and scales
 * proportionally for `fontScale > 1.0f` (clamped to `[1.0f, maxScale]`) so initials, monograms,
 * and numeric badges stay centered and unclipped at 1.5x–2.0x Android font scale and in-app
 * Large Type mode.
 */
fun scaledAvatarSize(
    baseSize: Dp,
    fontScale: Float,
    maxScale: Float = DEFAULT_MAX_AVATAR_FONT_SCALE,
): Dp {
    val safeBase = if (baseSize.value.isFinite() && baseSize > 0.dp) baseSize else 0.dp
    val safeMax = if (maxScale.isFinite() && maxScale >= 1.0f) maxScale else 1.0f
    val effectiveScale = if (fontScale.isFinite()) {
        fontScale.coerceIn(1.0f, safeMax)
    } else {
        1.0f
    }
    return safeBase * effectiveScale
}

/**
 * Composition-aware overload of [scaledAvatarSize] that reads [currentEffectiveFontScale] so both
 * Android OS font scale and in-app Large Type mode scale avatar and badge dimensions consistently.
 */
@Composable
@ReadOnlyComposable
fun scaledAvatarSize(
    baseSize: Dp,
): Dp = scaledAvatarSize(
    baseSize = baseSize,
    fontScale = currentEffectiveFontScale(),
)

/**
 * Reusable font-scale-adaptive initials/monogram badge backed by [scaledAvatarSize] and
 * [Modifier.defaultMinSize].
 *
 * At default font scale (`<= 1.0f`), renders at the exact [baseSize] square dimension while
 * scaling proportionally at 1.5x–2.0x font scale and Large Type mode so single- or two-character
 * initials remain centered and unclipped across all themed layout packs.
 */
@Composable
fun ThemedInitialsBadge(
    text: String,
    baseSize: Dp,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    shape: Shape = LocalLinkpointLook.current.badgeShape,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    border: BorderStroke? = null,
    horizontalPadding: Dp = 2.dp,
    verticalPadding: Dp = 1.dp,
    fallbackContent: (@Composable () -> Unit)? = null,
) {
    val minSize = scaledAvatarSize(baseSize)
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minSize, minHeight = minSize)
            .clip(shape)
            .background(containerColor)
            .then(
                if (border != null) {
                    Modifier.themedBorder(border = border, shape = shape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        if (text.isNotEmpty()) {
            Text(
                text = text,
                style = textStyle,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            fallbackContent?.invoke()
        }
    }
}
