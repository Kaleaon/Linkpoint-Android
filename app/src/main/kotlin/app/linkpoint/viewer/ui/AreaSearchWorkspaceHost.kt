package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer

/**
 * Shared wide-grid host for [AreaSearchPanel] used by both [NavDestination.OBJECTS] and
 * [MoreScreen.AREA_SEARCH] so the search results and inline categorized object inspector
 * expand past single-column reading caps to reach the 600dp two-column threshold on tablets.
 */
@Composable
internal fun AreaSearchWorkspaceHost(
    host: ViewerHost,
    useDefaultPaddingWithoutShellOverlay: Boolean,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
    ResponsiveScreenContainer(
        widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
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
