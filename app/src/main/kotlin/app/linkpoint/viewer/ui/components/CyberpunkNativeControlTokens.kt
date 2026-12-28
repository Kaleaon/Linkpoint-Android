package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ResolvedLook

internal data class CyberpunkSwitchColors(
    val track: Color,
    val thumb: Color,
    val border: Color,
    val borderWidth: Dp,
)

internal fun resolveCyberpunkSwitchColors(
    resolved: ResolvedLook,
    checked: Boolean,
): CyberpunkSwitchColors = CyberpunkSwitchColors(
    track = if (checked) resolved.controlTrackOn else resolved.controlTrackOff,
    thumb = if (checked) resolved.controlThumbOn else resolved.controlThumbOff,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    borderWidth = 1.25.dp.coerceAtLeast(resolved.controlBorderWidth),
)

internal data class CyberpunkCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val borderWidth: Dp,
    val checkTint: Color,
)

internal fun resolveCyberpunkCheckboxColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    checked: Boolean,
): CyberpunkCheckboxColors = CyberpunkCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else colorScheme.surfaceContainerLowest,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    borderWidth = 1.5.dp.coerceAtLeast(resolved.controlBorderWidth),
    checkTint = resolved.controlThumbOn,
)

internal data class CyberpunkRadioColors(
    val ringFill: Color,
    val border: Color,
    val borderWidth: Dp,
    val pipFill: Color,
)

internal fun resolveCyberpunkRadioColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    selected: Boolean,
): CyberpunkRadioColors = CyberpunkRadioColors(
    ringFill = colorScheme.surfaceContainerLowest,
    border = if (selected) resolved.controlTrackOn else resolved.controlBorder,
    borderWidth = 1.5.dp.coerceAtLeast(resolved.controlBorderWidth),
    pipFill = resolved.controlTrackOn,
)

internal data class CyberpunkSliderThumbColors(
    val fill: Color,
    val border: Color,
    val borderWidth: Dp,
)

internal fun resolveCyberpunkSliderThumbColors(
    resolved: ResolvedLook,
): CyberpunkSliderThumbColors = CyberpunkSliderThumbColors(
    fill = resolved.controlTrackOn,
    border = resolved.controlThumbOn,
    borderWidth = 1.dp.coerceAtLeast(resolved.controlBorderWidth),
)
