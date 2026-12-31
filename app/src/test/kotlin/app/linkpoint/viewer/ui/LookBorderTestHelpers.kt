package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class ObservedBorder(
    val width: Dp,
    val color: Color?,
    val shape: Shape,
)

internal fun SemanticsNode.observedBorders(): List<ObservedBorder> = layoutInfo.observedBorders()

internal fun LayoutInfo.observedBorders(): List<ObservedBorder> = getModifierInfo().mapNotNull { info ->
    val mod = info.modifier
    if (mod.javaClass.simpleName != "BorderModifierNodeElement") return@mapNotNull null
    val widthField = mod.javaClass.declaredFields.firstOrNull { it.name == "width" } ?: return@mapNotNull null
    val brushField = mod.javaClass.declaredFields.firstOrNull { it.name == "brush" } ?: return@mapNotNull null
    val shapeField = mod.javaClass.declaredFields.firstOrNull { it.name == "shape" } ?: return@mapNotNull null
    widthField.isAccessible = true
    brushField.isAccessible = true
    shapeField.isAccessible = true
    val width = when (val raw = widthField.get(mod)) {
        is Dp -> raw
        is Float -> raw.dp
        else -> return@mapNotNull null
    }
    val brush = brushField.get(mod)
    val color = (brush as? SolidColor)?.value
    val shape = shapeField.get(mod) as? Shape ?: return@mapNotNull null
    ObservedBorder(width = width, color = color, shape = shape)
}

internal fun SemanticsNode.observedClipShapes(): List<Shape> = layoutInfo.getModifierInfo().mapNotNull { info ->
    val mod = info.modifier
    if (mod.javaClass.simpleName != "GraphicsLayerElement") return@mapNotNull null
    val clipField = mod.javaClass.declaredFields.firstOrNull { it.name == "clip" } ?: return@mapNotNull null
    val shapeField = mod.javaClass.declaredFields.firstOrNull { it.name == "shape" } ?: return@mapNotNull null
    clipField.isAccessible = true
    shapeField.isAccessible = true
    val clip = clipField.get(mod) as? Boolean ?: return@mapNotNull null
    if (!clip) return@mapNotNull null
    shapeField.get(mod) as? Shape
}

internal fun SemanticsNode.observedBackgroundColors(): List<Color> = layoutInfo.getModifierInfo().mapNotNull { info ->
    val mod = info.modifier
    if (mod.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
    val colorField = mod.javaClass.declaredFields.firstOrNull { it.name == "color" } ?: return@mapNotNull null
    colorField.isAccessible = true
    when (val raw = colorField.get(mod)) {
        is Color -> raw
        is Long -> Color(raw.toULong())
        else -> null
    }
}
