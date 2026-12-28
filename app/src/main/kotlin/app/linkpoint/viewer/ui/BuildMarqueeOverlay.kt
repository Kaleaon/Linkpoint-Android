package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect

/**
 * Bundled Box Select and Copy Selection mode state & callbacks passed from live or offline
 * Build Studio hosts into [BuildStudioSheet] and [BuildStudioCreateTab].
 */
data class BuildStudioSelectionModes(
    val boxSelectEnabled: Boolean = false,
    val onToggleBoxSelect: (Boolean) -> Unit = {},
    val copySelectionEnabled: Boolean = false,
    val copySelectionKeepTool: Boolean = false,
    val copySelectionCenterCopy: Boolean = true,
    val copySelectionRotateCopy: Boolean = true,
    val onToggleCopySelection: (Boolean) -> Unit = {},
    val onToggleCopySelectionKeepTool: (Boolean) -> Unit = {},
    val onToggleCopySelectionCenterCopy: (Boolean) -> Unit = {},
    val onToggleCopySelectionRotateCopy: (Boolean) -> Unit = {},
)

internal fun WorldScreenState.buildStudioSelectionModes(): BuildStudioSelectionModes = BuildStudioSelectionModes(
    boxSelectEnabled = buildBoxSelectMode,
    onToggleBoxSelect = { enabled ->
        buildBoxSelectMode = enabled
        if (enabled) {
            buildEditLinkedMode = false
            buildCopySelectionMode = false
            val currentObj = buildStudioTarget?.first?.obj
            if (currentObj != null) {
                val rootObj = host.session.scene.linksetRoot(currentObj)
                if (rootObj != null && rootObj.localId != currentObj.localId) {
                    selectBuildStudioObject(rootObj)
                }
            }
        } else {
            buildMarqueeRect = null
        }
    },
    copySelectionEnabled = buildCopySelectionMode,
    copySelectionKeepTool = buildCopySelectionKeepTool,
    copySelectionCenterCopy = buildCopySelectionCenterCopy,
    copySelectionRotateCopy = buildCopySelectionRotateCopy,
    onToggleCopySelection = { enabled ->
        buildCopySelectionMode = enabled
        if (enabled) {
            buildEditLinkedMode = false
            buildBoxSelectMode = false
            buildMarqueeRect = null
        }
    },
    onToggleCopySelectionKeepTool = { buildCopySelectionKeepTool = it },
    onToggleCopySelectionCenterCopy = { buildCopySelectionCenterCopy = it },
    onToggleCopySelectionRotateCopy = { buildCopySelectionRotateCopy = it },
)

/**
 * 2D viewport overlay for Build Studio Box Select and Copy Selection modes.
 *
 * Renders:
 * - A floating top-center status pill showing the active mode and selection count.
 * - A translucent dashed selection rectangle with corner handles while dragging in Box Select mode.
 */
@Composable
internal fun BuildMarqueeOverlay(
    marqueeRect: MarqueeSelectionRect?,
    boxSelectEnabled: Boolean,
    copySelectionEnabled: Boolean,
    selectedCount: Int,
    modifier: Modifier = Modifier,
) {
    if (!boxSelectEnabled && !copySelectionEnabled && marqueeRect == null) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    Box(modifier = modifier.fillMaxSize()) {
        if (marqueeRect != null && (marqueeRect.width > 1f || marqueeRect.height > 1f)) {
            val strokeColor = cs.primary
            val fillColor = cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("build_marquee_selection_box"),
            ) {
                val topLeft = Offset(marqueeRect.left, marqueeRect.top)
                val rectSize = Size(marqueeRect.width, marqueeRect.height)
                val dashPx = 8.dp.toPx()
                val gapPx = 5.dp.toPx()
                val strokePx = 2.dp.toPx()
                val handleRadiusPx = 4.dp.toPx()

                drawRect(
                    color = fillColor,
                    topLeft = topLeft,
                    size = rectSize,
                )
                drawRect(
                    color = strokeColor,
                    topLeft = topLeft,
                    size = rectSize,
                    style = Stroke(
                        width = strokePx,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f),
                    ),
                )
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = Offset(marqueeRect.left, marqueeRect.top))
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = Offset(marqueeRect.right, marqueeRect.top))
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = Offset(marqueeRect.left, marqueeRect.bottom))
                drawCircle(color = strokeColor, radius = handleRadiusPx, center = Offset(marqueeRect.right, marqueeRect.bottom))
            }
        }

        val pillText = when {
            boxSelectEnabled && selectedCount > 0 ->
                stringResource(R.string.world_build_studio_marquee_pill_drag_count, selectedCount)

            boxSelectEnabled ->
                stringResource(R.string.world_build_studio_marquee_pill_drag)

            copySelectionEnabled ->
                stringResource(R.string.world_build_studio_copy_pill_hint)

            else -> null
        }
        if (pillText != null) {
            ThemedSurface(
                containerColor = cs.hudOverlaySurface(look),
                contentColor = cs.onSurface,
                shape = look.badgeShape,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = density.sectionSpacing)
                    .testTag("build_selection_mode_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.microSpacing),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(color = cs.primary, shape = CircleShape),
                    )
                    Text(
                        text = pillText,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                    )
                }
            }
        }
    }
}
