package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ResolvedLook

@Immutable
data class ThemedBorderSpec(
    val width: Dp,
    val color: Color,
    val shape: Shape,
)

fun resolveThemedBorderShape(
    look: ResolvedLook,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
): Shape = when (role) {
    ThemedSurfaceRole.CARD -> look.cardShape
    ThemedSurfaceRole.TILE -> look.tileShape
    ThemedSurfaceRole.BADGE -> look.badgeShape
    ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.panelShape
}

fun resolveThemedBorderSpec(
    look: ResolvedLook,
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
    allowOnTonal: Boolean = false,
    normalizeNeutralOutline: Boolean = true,
): ThemedBorderSpec {
    val suppressForRetroBevel = !allowOnRetroBevel && look.usesRetroBevelChrome()
    val suppressForTonal = shouldSuppressTonalSurfaceBorder(
        look = look,
        useDefaultBorder = !allowOnTonal,
        border = null,
    )
    val resolvedColor = when {
        color != null -> look.resolveInteractiveBorderColor(
            color = color,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
            normalizeNeutralOutline = normalizeNeutralOutline,
        )

        containerColor != null -> look.resolveInteractiveBorderColor(
            color = look.controlBorder,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
            clampOpaque = true,
            normalizeNeutralOutline = normalizeNeutralOutline,
        )

        else -> look.controlBorder
    }
    val rawWidth = width ?: look.controlBorderWidth
    val resolvedWidth = when {
        suppressForRetroBevel || suppressForTonal -> 0.dp

        enforceMinWidth && rawWidth > 0.dp && resolvedColor != Color.Transparent ->
            rawWidth.coerceAtLeast(look.controlBorderWidth)

        else -> rawWidth
    }
    return ThemedBorderSpec(
        width = resolvedWidth,
        color = resolvedColor,
        shape = shape ?: resolveThemedBorderShape(look, role),
    )
}
