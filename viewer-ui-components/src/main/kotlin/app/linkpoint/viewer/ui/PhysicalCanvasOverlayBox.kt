package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier

/**
 * Anchors canvas-aligned overlay children to the physical top-left origin regardless of
 * [androidx.compose.ui.platform.LocalLayoutDirection].
 *
 * Pair children inside this container with [androidx.compose.foundation.layout.absoluteOffset]
 * so physical left-origin `Canvas` coordinates stay aligned in both LTR and RTL locales while
 * preserving the ambient [androidx.compose.ui.platform.LocalLayoutDirection] for localized text
 * and accessibility semantics inside overlay badges and tooltips.
 */
@Composable
fun PhysicalCanvasOverlayBox(
    modifier: Modifier = Modifier,
    propagateMinConstraints: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier,
        contentAlignment = AbsoluteAlignment.TopLeft,
        propagateMinConstraints = propagateMinConstraints,
        content = content,
    )
}
