package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.ui.components.StargateChevronSegmentCache
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider

@Composable
internal fun StargateFloaterChevronBadge(
    panelId: String,
    chevronColor: Color,
    isFocused: Boolean,
    highContrast: Boolean,
    modifier: Modifier = Modifier,
) {
    val chevronPath = remember { Path() }
    val segmentCache = remember { StargateChevronSegmentCache() }
    Canvas(
        modifier = modifier
            .size(
                width = STARGATE_CHEVRON_BADGE_WIDTH,
                height = STARGATE_CHEVRON_BADGE_HEIGHT,
            )
            .clearAndSetSemantics {
                testTag = "floater_stargate_chevron_badge_$panelId"
            },
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val segments = segmentCache.getOrCompute(
            totalWidth = size.width,
            count = 2,
            preferredGapPx = 2.dp.toPx(),
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
        if (segments.isEmpty()) return@Canvas
        val strokePx = if (highContrast) 2.dp.toPx() else 1.5.dp.toPx()
        for (segment in segments) {
            val left = segment.left
            val segWidth = segment.width
            val tip = 2.dp.toPx().coerceAtMost(segWidth * 0.35f)
            chevronPath.rewind()
            chevronPath.moveTo(left + tip, 0f)
            chevronPath.lineTo(left + segWidth - tip, 0f)
            chevronPath.lineTo(left + segWidth, size.height)
            chevronPath.lineTo(left, size.height)
            chevronPath.close()
            if (isFocused) {
                drawPath(path = chevronPath, color = chevronColor)
            } else {
                drawPath(
                    path = chevronPath,
                    color = chevronColor,
                    style = Stroke(width = strokePx),
                )
            }
        }
    }
}

@Composable
internal fun StargateTacticalFloaterHeaderDivider(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    geometry: StargateHeaderRuleGeometry,
    highContrast: Boolean,
) {
    val accentColor = if (chrome.stargateTacticalDividerColor != Color.Unspecified) {
        chrome.stargateTacticalDividerColor
    } else {
        chrome.headerAccentRuleColor
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(chrome.windowSurface),
    ) {
        StargateChevronTelemetryAccent(
            activeIndex = geometry.activeChevronIndex,
            chevronCount = geometry.chevronCount,
            accentColor = accentColor,
            surfaceBackground = chrome.windowSurface,
            highContrast = highContrast,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = geometry.horizontalInset,
                    vertical = geometry.verticalPadding,
                )
                .height(geometry.chevronStripHeight)
                .clearAndSetSemantics {
                    testTag = "floater_stargate_chevron_accent_$panelId"
                },
        )
        ThemedHorizontalDivider(
            thickness = geometry.dividerStrokeWidth,
            color = accentColor,
            modifier = Modifier.clearAndSetSemantics {
                testTag = "floater_stargate_divider_$panelId"
            },
        )
    }
}
