package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.PredictiveBackDrawerContainer
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.cappedFractionalWidth
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion

@Composable
internal fun PlacesDrawerModalOverlay(
    placesTitle: String,
    isFullWidth: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 420.dp,
    content: @Composable (dismissOverlay: () -> Unit) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val hostSnack = LocalSnackbarHostState.current
    val localSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: localSnack
    val motion = rememberEffectiveLinkpointMotion()
    val targetWidthFraction = if (isFullWidth) 1f else 0.90f
    val effectiveWidthFraction = if (motion.isMotionCollapsed) {
        targetWidthFraction
    } else {
        val animatedWidthFraction by animateFloatAsState(
            targetValue = targetWidthFraction,
            animationSpec = motion.reflowSpec(),
            label = "places_drawer_width_fraction",
        )
        animatedWidthFraction
    }
    var backProgress by remember { mutableFloatStateOf(0f) }
    val scrimAlpha = PredictiveBackDefaults.computeDrawerTransform(
        progress = backProgress,
        widthPx = 0f,
        baseScrimAlpha = 0.55f,
        reducedMotion = motion.isMotionCollapsed,
    ).scrimAlpha
    AccessibleModalOverlayHost(
        paneTitle = placesTitle,
        onDismiss = onDismiss,
        modifier = modifier,
        scrimColor = cs.scrim.copy(alpha = scrimAlpha),
        overlayTestTag = "places_drawer_overlay",
        scrimTestTag = "places_drawer_scrim",
    ) { headerFocusRequester, dismissOverlay ->
        PredictiveBackDrawerContainer(
            onDismiss = dismissOverlay,
            onProgressChanged = { backProgress = it },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .cappedFractionalWidth(
                    fraction = effectiveWidthFraction,
                    maxWidth = if (isFullWidth) Dp.Unspecified else maxWidth,
                ),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = if (isFullWidth) RectangleShape else LocalLinkpointLayout.current.startDockedDrawerShape(),
                containerColor = look.panelSurface,
                useDefaultBorder = !isFullWidth,
                modifier = Modifier
                    .fillMaxSize()
                    .safeAreaChromePadding()
                    .imePadding()
                    .accessibleOverlayPane(placesTitle)
                    .testTag("places_drawer"),
            ) {
                CompositionLocalProvider(
                    LocalPanelHeaderFocusRequester provides headerFocusRequester,
                    LocalSnackbarHostState provides snack,
                ) {
                    content(dismissOverlay)
                }
            }
        }
        LinkpointSnackbarHost(
            hostState = snack,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
