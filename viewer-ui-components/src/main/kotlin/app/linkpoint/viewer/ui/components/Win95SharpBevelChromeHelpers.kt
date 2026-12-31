package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolves the uniform frame inset required so children inside a sharp 3D bevel container
 * (such as Windows 95 double-bevel bars, headers, HUD panels, or floating windows) sit cleanly
 * inside the outer bevel rings drawn by [retroBevelChrome] or [ThemedSurface].
 *
 * Returns `bevelThicknessFor(look, layout) * 2` for sharp double-bevel looks (4dp for Win95),
 * `bevelThicknessFor(look, layout)` for sharp single-bevel looks (such as 1.25dp for Winamp),
 * and `0.dp` for non-sharp or non-bevel looks.
 */
fun resolveSharpBevelFrameInset(
    look: ResolvedLook,
    layout: LayoutPack,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(layout),
): Dp {
    if (!isSharpBevel) return 0.dp
    val thickness = bevelThicknessFor(look, layout)
    return if (look.retroControlBevel.doubleBevel) thickness * 2 else thickness
}

/**
 * Applies uniform sharp-bevel frame inset padding so child controls clear the outer 3D bevel
 * border rings. Returns [this] unchanged when [resolveSharpBevelFrameInset] resolves to `0.dp`.
 */
fun Modifier.sharpBevelFrameInset(
    look: ResolvedLook,
    layout: LayoutPack,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(layout),
): Modifier {
    val inset = resolveSharpBevelFrameInset(
        look = look,
        layout = layout,
        isSharpBevel = isSharpBevel,
    )
    return if (inset > 0.dp) padding(inset) else this
}

/**
 * Returns `true` when classic Windows 95 sharp-bevel chrome (4dp double bevel and vibrant
 * titlebar gradient band) is active for [look] and [layout].
 */
fun isWin95SharpBevelChrome(
    look: ResolvedLook,
    layout: LayoutPack,
): Boolean = layout.navChrome == NavChrome.WIN95_CLASSIC &&
    LookResolver.isSharpBevel(layout) &&
    look.retroControlBevel.enabled

/**
 * Reusable classic Windows 95 HUD titlebar band rendered with contrast-verified horizontal
 * gradient stops from [resolveWin95TitlebarGradientColors].
 */
@Composable
fun Win95HudTitlebarBand(
    title: String,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.labelSmall,
    titleFontWeight: FontWeight = FontWeight.Bold,
    titleModifier: Modifier = Modifier,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
    contentPadding: PaddingValues = PaddingValues(
        start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
        end = LocalLinkpointDensity.current.microSpacing,
        top = LocalLinkpointDensity.current.microSpacing,
        bottom = LocalLinkpointDensity.current.microSpacing,
    ),
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val titlebarColors = resolveWin95TitlebarGradientColors(
        colorScheme = cs,
        highContrast = look.highContrast,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(titlebarColors.start, titlebarColors.end)))
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = horizontalArrangement,
    ) {
        leadingContent?.invoke(this)
        Text(
            text = title,
            style = titleStyle,
            fontWeight = titleFontWeight,
            color = titlebarColors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = titleModifier.weight(1f),
        )
        trailingContent?.invoke(this)
    }
}
