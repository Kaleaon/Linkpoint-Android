package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Visual rule style for [ThemedHorizontalDivider] and [ThemedVerticalDivider].
 *
 * - [SINGLE]: Standard structural separator using the active pack's resolved `controlBorderWidth`
 *   (`1.dp` or `1.5.dp`) and WCAG-verified `headerDividerColor`.
 * - [DOUBLE_EDITORIAL]: Dual-rule editorial separator pairing a primary heavy rule with a
 *   secondary hairline rule (`0.5.dp`) separated by a `2.dp` gap, matching editorial headers.
 * - [SUBTLE]: Hairline-weight subtle divider preserving WCAG AA chrome contrast (`>= 3.0:1`)
 *   while stepping thickness down proportionally to the active pack's border weight.
 */
enum class ThemedDividerStyle {
    SINGLE,
    DOUBLE_EDITORIAL,
    SUBTLE,
}

@Immutable
internal data class ResolvedThemedDividerStyle(
    val color: Color,
    val thickness: Dp,
    val secondaryColor: Color,
    val secondaryThickness: Dp,
    val doubleRuleGap: Dp = 2.dp,
    val isEtchedBevel: Boolean = false,
)
