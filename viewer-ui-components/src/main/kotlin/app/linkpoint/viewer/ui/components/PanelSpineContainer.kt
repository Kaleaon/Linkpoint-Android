package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook

val LocalPanelSpineHeaderHeightReporter = compositionLocalOf<((Int) -> Unit)?> { null }
val LocalEmbeddedInPanelSpine = compositionLocalOf { false }

@Composable
fun PanelSpineDecoration(
    spine: PanelSpineStyle,
    accentColor: Color,
    topSweepBarHeight: Dp? = null,
) {
    val cs = MaterialTheme.colorScheme
    when (spine) {
        PanelSpineStyle.NONE -> Unit

        PanelSpineStyle.LCARS_ELBOW -> LcarsPanelSpine(
            accentColor = accentColor,
            secondaryColor = cs.secondary,
            tertiaryColor = cs.tertiary,
            topSweepBarHeight = topSweepBarHeight,
        )

        PanelSpineStyle.ART_DECO_RULE -> Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(accentColor),
        )
    }
}

@Composable
fun PanelSpineContainer(
    spine: PanelSpineStyle,
    accentColor: Color,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    if (spine != PanelSpineStyle.NONE && !LocalEmbeddedInPanelSpine.current) {
        var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val reportHeaderHeight: (Int) -> Unit = remember {
            { heightPx ->
                if (measuredHeaderHeightPx != heightPx) {
                    measuredHeaderHeightPx = heightPx
                }
            }
        }
        val topSweepBarHeight = if (measuredHeaderHeightPx > 0) {
            with(density) { measuredHeaderHeightPx.toDp() }
        } else {
            null
        }
        CompositionLocalProvider(
            LocalPanelSpineHeaderHeightReporter provides reportHeaderHeight,
            LocalEmbeddedInPanelSpine provides true,
        ) {
            // Single persistent Layout across fillHeight toggles avoids IntrinsicSize.Min crashes
            // on SubcomposeLayout descendants and prevents unmounting panelColumn / detaching focus.
            val lcars = LocalLinkpointLook.current.lcars
            val spineWidthDp = when (spine) {
                PanelSpineStyle.LCARS_ELBOW -> lcars.panelSpineTotalWidth
                PanelSpineStyle.ART_DECO_RULE -> 3.dp
                PanelSpineStyle.NONE -> 0.dp
            }
            Layout(
                modifier = if (fillHeight) modifier.fillMaxSize() else modifier.fillMaxWidth(),
                content = {
                    PanelSpineDecoration(
                        spine = spine,
                        accentColor = accentColor,
                        topSweepBarHeight = topSweepBarHeight,
                    )
                    content(Modifier)
                },
            ) { measurables, constraints ->
                val spineWidthPx = spineWidthDp.roundToPx().coerceAtMost(constraints.maxWidth)
                val contentMaxWidth = (constraints.maxWidth - spineWidthPx).coerceAtLeast(0)
                val contentMinWidth = if (constraints.hasBoundedWidth) contentMaxWidth else 0
                val contentMinHeight = if (fillHeight && constraints.hasBoundedHeight) constraints.maxHeight else constraints.minHeight
                val contentConstraints = constraints.copy(
                    minWidth = contentMinWidth,
                    maxWidth = contentMaxWidth,
                    minHeight = contentMinHeight,
                )
                val contentPlaceable = measurables[1].measure(contentConstraints)
                val totalHeight = if (fillHeight && constraints.hasBoundedHeight) {
                    constraints.maxHeight
                } else {
                    contentPlaceable.height.coerceIn(constraints.minHeight, constraints.maxHeight)
                }
                val spinePlaceable = measurables[0].measure(
                    Constraints.fixed(width = spineWidthPx, height = totalHeight),
                )
                val totalWidth = (spinePlaceable.width + contentPlaceable.width)
                    .coerceIn(constraints.minWidth, constraints.maxWidth)
                layout(totalWidth, totalHeight) {
                    spinePlaceable.placeRelative(0, 0)
                    contentPlaceable.placeRelative(spinePlaceable.width, 0)
                }
            }
        }
    } else {
        content(if (fillHeight) modifier.fillMaxSize() else modifier.fillMaxWidth())
    }
}
