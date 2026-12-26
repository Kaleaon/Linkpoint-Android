package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer

/**
 * Shared full-workspace host for [AreaSearchPanel] used by both [NavDestination.OBJECTS] and
 * [MoreScreen.AREA_SEARCH] so tablet viewports span the full content pane across all layout packs.
 */
@Composable
internal fun AreaSearchWorkspaceHost(
    host: ViewerHost,
    useDefaultPaddingWithoutShellOverlay: Boolean,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
    ResponsiveScreenContainer(
        widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
        contentPadding = if (hasShellOverlayBottom) {
            PaddingValues(
                start = densityTokens.screenPadding,
                top = densityTokens.screenPadding,
                end = densityTokens.screenPadding,
            )
        } else if (useDefaultPaddingWithoutShellOverlay) {
            null
        } else {
            densityTokens.screenContentPadding
        },
    ) {
        AreaSearchPanel(host = host)
    }
}
