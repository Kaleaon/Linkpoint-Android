package app.linkpoint.viewer.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import app.linkpoint.viewer.theme.LocalHighContrastEnabled

internal fun resolveThemedDisabledAlpha(highContrast: Boolean): Float = if (highContrast) {
    ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
} else {
    ThemedControlStateTokens.DISABLED_ALPHA
}

internal fun Modifier.applyThemedDisabledAlpha(disabledAlpha: Float?): Modifier = if (disabledAlpha != null) {
    this.alpha(disabledAlpha)
} else {
    this then ThemedEnabledStateElement
}

internal object ThemedEnabledStateElement : ModifierNodeElement<ThemedEnabledStateNode>() {
    override fun create(): ThemedEnabledStateNode = ThemedEnabledStateNode()

    override fun update(node: ThemedEnabledStateNode) {
        // Alpha is resolved dynamically from LocalHighContrastEnabled during measure/placement.
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "themedEnabledState"
        properties["enabled"] = false
    }

    override fun equals(other: Any?): Boolean = other is ThemedEnabledStateElement

    override fun hashCode(): Int = javaClass.hashCode()
}

internal class ThemedEnabledStateNode :
    Modifier.Node(),
    CompositionLocalConsumerModifierNode,
    LayoutModifierNode {

    internal var lastAppliedAlpha: Float = 1f
        private set

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val alphaValue = resolveThemedDisabledAlpha(
            highContrast = currentValueOf(LocalHighContrastEnabled),
        )
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                lastAppliedAlpha = alphaValue
                alpha = alphaValue
            }
        }
    }
}
