package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Compact Stargate Command tactical header divider featuring an angled chevron anchor bar,
 * primary tactical rule line, and terminal lock tick. Uses [stargateTacticalColors] for WCAG 2.2
 * AA non-text contrast across light, dark, and high-contrast palettes, mirrors cleanly in RTL,
 * stays within [height] (default `4.dp`) to avoid vertical overflow, and clears TalkBack semantics.
 */
@Composable
fun StargateTacticalRuleDivider(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = LocalThemedSurfaceBackdropColor.current ?: MaterialTheme.colorScheme.surface,
    highContrast: Boolean = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast,
    height: Dp = 4.dp,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
    testTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val tactical = remember(cs, accentColor, surfaceBackground, highContrast) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = surfaceBackground,
            highContrast = highContrast,
        )
    }
    val anchorPath = remember { Path() }
    val isRtl = layoutDirection == LayoutDirection.Rtl
    Canvas(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clearAndSetSemantics {}
            .fillMaxWidth()
            .height(height)
            .clipToBounds(),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 0f) return@Canvas
        val ruleStroke = resolveStargateTacticalStrokeWidth(
            highContrast = highContrast,
            baseWidth = 1.25.dp,
        ).toPx().coerceIn(1f, h)
        val centerY = h * 0.5f
        val anchorWidth = 14.dp.toPx().coerceAtMost(w * 0.22f)
        val gap = 3.dp.toPx().coerceAtMost(w * 0.08f)
        val tickWidth = 4.dp.toPx().coerceAtMost(w * 0.1f)
        val bevel = 2.dp.toPx().coerceAtMost(anchorWidth * 0.35f)

        fun mapX(ltrX: Float): Float = if (isRtl) w - ltrX else ltrX

        // Leading angled chevron anchor bar
        if (anchorWidth >= 3f) {
            anchorPath.rewind()
            anchorPath.moveTo(mapX(0f), 0f)
            anchorPath.lineTo(mapX(anchorWidth - bevel), 0f)
            anchorPath.lineTo(mapX(anchorWidth), h)
            anchorPath.lineTo(mapX(0f), h)
            anchorPath.close()
            drawPath(path = anchorPath, color = tactical.chevronActive)
        }

        val ruleStartLtr = if (anchorWidth >= 3f) (anchorWidth + gap).coerceAtMost(w) else 0f
        val ruleEndLtr = (w - tickWidth - gap).coerceAtLeast(ruleStartLtr)
        if (ruleEndLtr > ruleStartLtr) {
            drawLine(
                color = tactical.divider,
                start = Offset(mapX(ruleStartLtr), centerY),
                end = Offset(mapX(ruleEndLtr), centerY),
                strokeWidth = ruleStroke,
                cap = StrokeCap.Butt,
            )
        }

        // Terminal lock tick
        val tickStartLtr = (w - tickWidth).coerceAtLeast(ruleStartLtr)
        if (w - tickStartLtr >= 1f) {
            drawLine(
                color = tactical.chevronIdle,
                start = Offset(mapX(tickStartLtr), centerY),
                end = Offset(mapX(w), centerY),
                strokeWidth = (ruleStroke * 1.35f).coerceAtMost(h),
                cap = StrokeCap.Butt,
            )
        }
    }
}
