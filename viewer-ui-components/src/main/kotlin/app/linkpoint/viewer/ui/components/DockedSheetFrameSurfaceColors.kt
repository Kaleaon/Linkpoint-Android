package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Pure, JVM-testable resolved surface colors for [ThemedDockedSheetSurface]'s outer frame
 * decoration so Stargate Command (and sibling tactical frames) clamp top brackets and chevron
 * notches against the embedded panel header tint when no drag handle sits above the header.
 */
@Immutable
data class DockedSheetFrameSurfaceColors(
    val topSurfaceColor: Color?,
    val frameContainerColor: Color,
    val showChevronNotches: Boolean,
)

/**
 * Resolves [ThemedDockedSheetSurface]'s frame container and top-zone surface colors from
 * [ModalChromeTokens] and optional caller overrides.
 */
fun resolveDockedSheetFrameSurfaceColors(
    tokens: ModalChromeTokens,
    hasTopDragHandle: Boolean,
    topSurfaceColor: Color? = null,
    frameContainerColor: Color? = null,
): DockedSheetFrameSurfaceColors {
    val resolvedFrameContainerColor = frameContainerColor ?: tokens.opaqueSurfaceRef
    val resolvedTopSurfaceColor = topSurfaceColor ?: if (!hasTopDragHandle) {
        tokens.panelStyle.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent }
    } else {
        null
    }
    return DockedSheetFrameSurfaceColors(
        topSurfaceColor = resolvedTopSurfaceColor,
        frameContainerColor = resolvedFrameContainerColor,
        showChevronNotches = !hasTopDragHandle,
    )
}
