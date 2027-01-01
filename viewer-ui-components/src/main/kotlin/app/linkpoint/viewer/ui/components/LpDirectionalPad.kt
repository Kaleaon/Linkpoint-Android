package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Single interactive cell action inside [LpDirectionalPad].
 */
data class LpDirectionalPadAction(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val testTag: String? = null,
    val iconTestTag: String? = null,
    val enabled: Boolean = true,
)

/**
 * Visual button chrome used by [LpDirectionalPad] cells.
 */
enum class LpDirectionalPadButtonStyle {
    FILLED_TONAL,
    ICON,
}

/**
 * Shared 3x3 spatial cross directional pad matching `linkpoint-design`'s `DirectionalPad`
 * (`DirectionalPad.jsx`):
 * - Row 1: `[spacer]`, [up], `[spacer]`
 * - Row 2: [left], [center] (or `[spacer]` when `null`), [right]
 * - Row 3: `[spacer]`, [down], `[spacer]`
 *
 * Corner spacers (and the center spacer when [center] is omitted) are non-focusable and
 * cleared from accessibility semantics so keyboard focus and screen readers traverse only
 * interactive controls.
 */
@Composable
fun LpDirectionalPad(
    up: LpDirectionalPadAction,
    down: LpDirectionalPadAction,
    left: LpDirectionalPadAction,
    right: LpDirectionalPadAction,
    modifier: Modifier = Modifier,
    center: LpDirectionalPadAction? = null,
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 20.dp,
    gridSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    buttonShape: Shape = LocalLinkpointLook.current.buttonShape,
    buttonStyle: LpDirectionalPadButtonStyle = LpDirectionalPadButtonStyle.FILLED_TONAL,
    fillCellWidth: Boolean = false,
    iconTint: Color = Color.Unspecified,
    groupContentDescription: String? = null,
    testTag: String? = null,
) {
    val containerModifier = modifier
        .then(if (fillCellWidth) Modifier.fillMaxWidth() else Modifier)
        .then(
            if (groupContentDescription != null) {
                Modifier.semantics { contentDescription = groupContentDescription }
            } else {
                Modifier
            },
        )
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)

    val rowModifier = if (fillCellWidth) Modifier.fillMaxWidth() else Modifier

    // Forced LTR so physical left/right positions and chevron glyphs never mirror in RTL locales.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = containerModifier,
            verticalArrangement = Arrangement.spacedBy(gridSpacing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Row 1: [Spacer] | Up | [Spacer]
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionalPadSpacer(buttonSize = buttonSize, fillCellWidth = fillCellWidth)
                DirectionalPadCell(
                    action = up,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    buttonShape = buttonShape,
                    buttonStyle = buttonStyle,
                    fillCellWidth = fillCellWidth,
                    iconTint = iconTint,
                )
                DirectionalPadSpacer(buttonSize = buttonSize, fillCellWidth = fillCellWidth)
            }

            // Row 2: Left | Center (optional) | Right
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionalPadCell(
                    action = left,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    buttonShape = buttonShape,
                    buttonStyle = buttonStyle,
                    fillCellWidth = fillCellWidth,
                    iconTint = iconTint,
                )
                if (center != null) {
                    DirectionalPadCell(
                        action = center,
                        buttonSize = buttonSize,
                        iconSize = iconSize,
                        buttonShape = buttonShape,
                        buttonStyle = buttonStyle,
                        fillCellWidth = fillCellWidth,
                        iconTint = iconTint,
                    )
                } else {
                    DirectionalPadSpacer(buttonSize = buttonSize, fillCellWidth = fillCellWidth)
                }
                DirectionalPadCell(
                    action = right,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    buttonShape = buttonShape,
                    buttonStyle = buttonStyle,
                    fillCellWidth = fillCellWidth,
                    iconTint = iconTint,
                )
            }

            // Row 3: [Spacer] | Down | [Spacer]
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionalPadSpacer(buttonSize = buttonSize, fillCellWidth = fillCellWidth)
                DirectionalPadCell(
                    action = down,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    buttonShape = buttonShape,
                    buttonStyle = buttonStyle,
                    fillCellWidth = fillCellWidth,
                    iconTint = iconTint,
                )
                DirectionalPadSpacer(buttonSize = buttonSize, fillCellWidth = fillCellWidth)
            }
        }
    }
}

@Composable
private fun RowScope.DirectionalPadSpacer(
    buttonSize: Dp,
    fillCellWidth: Boolean,
) {
    val spacerModifier = if (fillCellWidth) {
        Modifier
            .weight(1f)
            .height(buttonSize)
    } else {
        Modifier.size(buttonSize)
    }
    Spacer(modifier = spacerModifier.clearAndSetSemantics {})
}

@Composable
private fun RowScope.DirectionalPadCell(
    action: LpDirectionalPadAction,
    buttonSize: Dp,
    iconSize: Dp,
    buttonShape: Shape,
    buttonStyle: LpDirectionalPadButtonStyle,
    fillCellWidth: Boolean,
    iconTint: Color,
) {
    val baseModifier = if (fillCellWidth) {
        Modifier
            .weight(1f)
            .defaultMinSize(minWidth = buttonSize, minHeight = buttonSize)
    } else {
        Modifier
            .defaultMinSize(minWidth = buttonSize, minHeight = buttonSize)
            .minimumInteractiveComponentSize()
    }
    val cellModifier = if (action.testTag != null) {
        baseModifier.testTag(action.testTag)
    } else {
        baseModifier
    }
    val iconModifier = Modifier
        .size(iconSize)
        .then(if (action.iconTestTag != null) Modifier.testTag(action.iconTestTag) else Modifier)

    when (buttonStyle) {
        LpDirectionalPadButtonStyle.FILLED_TONAL -> {
            ThemedFilledTonalIconButton(
                onClick = action.onClick,
                enabled = action.enabled,
                shape = buttonShape,
                modifier = cellModifier,
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = action.contentDescription,
                    tint = if (iconTint != Color.Unspecified) iconTint else LocalContentColor.current,
                    modifier = iconModifier,
                )
            }
        }

        LpDirectionalPadButtonStyle.ICON -> {
            ThemedIconButton(
                onClick = action.onClick,
                enabled = action.enabled,
                minSize = buttonSize,
                modifier = cellModifier,
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = action.contentDescription,
                    tint = if (iconTint != Color.Unspecified) iconTint else LocalContentColor.current,
                    modifier = iconModifier,
                )
            }
        }
    }
}
